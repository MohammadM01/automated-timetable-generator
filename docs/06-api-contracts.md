# REST API Contracts Overview — iSM Timetables

**Document Status:** `PARTIALLY IMPLEMENTED` (Phase 14.1 — **`83` of `113`** V1.0 operations implemented: `8/10` auth/identity + `12/13` school config/calendar + `14/14` teachers/principal/eligibilities/workload + `25/25` academic structure/subjects/curriculum + `24/24` teaching assignments/rules/preferences/locked lessons/snapshot; remaining `30` ops remain `PROPOSED`/`DEFERRED`)  
**Contract Version:** `1.0.0-draft` (OpenAPI `3.1.1`)  
**Base Path:** `/api/v1` (relative same-origin server URL)  
**Verified Baseline:** `72` FR (`51` Initial / `14` Advanced / `7` Future), `20` NFR, `23` BR, `20` CON-H, `10` CON-S, `40` AC, `15` EC, `20` OQ, `33` Core Tables (+ `2` Spring Session JDBC), `7` Backend Modules (`identity`, `schoolconfig`, `generation`, `scheduler`, `timetable`, `reporting`, `audit`).

---

## 1. Purpose & Design Philosophy

This specification defines the complete **V1.0 (Initial-Release)** REST API contract between the future React/TypeScript SPA and the Spring Boot modular monolith.

Key principles:
- **Workflow-oriented resources:** Endpoints mirror real school-principal workflows — *not* mechanical CRUD dumps of all 33 PostgreSQL tables.
- **Strict V1.0 boundary:** Deferred features (academic year rollover, holidays, shifts, triple blocks, room scheduling, substitutions, combined/split classes, bulk Excel imports, billing, AI) are **excluded** from the active OpenAPI specification.
- **Server-side session auth + CSRF:** Uses Spring Session JDBC (`HttpOnly` cookie) + SPA double-submit CSRF (`XSRF-TOKEN` / `X-XSRF-TOKEN`). **No JWT access tokens** for the web SPA (`OQ-015`).
- **Tenant derived from session:** Client-supplied `schoolId` / `tenantId` is never trusted as authorization proof (`BR-002`).
- **Honest asynchronous execution:** Timetable generation returns `202 Accepted` + `Location` + DB-persisted job polling with separated `status` and `outcome` (`BR-022`).
- **RFC 9457 Problem Details errors:** Machine-readable `application/problem+json` with stable `errorCode` and `correlationId`.
- **Optimistic concurrency & idempotency:** HTTP `ETag`/`If-Match` (paired with explicit revision fields on domain commands) + `Idempotency-Key` on generation and publication commands.

---

## 2. Domain Endpoint Summary (`113` Active V1.0 Operations)

| Domain | Count | Primary Spec Document |
| --- | ---: | --- |
| Authentication, Session & Membership | `10` | [authentication-api.md](api/authentication-api.md) |
| School Configuration & Calendar | `13` | [school-configuration-api.md](api/school-configuration-api.md) |
| Standards, Divisions, Subjects & Requirements | `25` | [academic-structure-api.md](api/academic-structure-api.md) |
| Teachers & Principal Teaching Profile | `14` | [teacher-management-api.md](api/teacher-management-api.md) |
| Teaching Assignments, Rules, Preferences & Locks | `25` | [teaching-assignment-api.md](api/teaching-assignment-api.md) / [scheduling-rules-and-locks-api.md](api/scheduling-rules-and-locks-api.md) |
| Asynchronous Timetable Generation | `5` | [scheduling-api.md](api/scheduling-api.md) |
| Timetable Management, Editing & Publication | `11` | [timetable-api.md](api/timetable-api.md) |
| Timetable Views, Reports & Exports | `9` | [reporting-api.md](api/reporting-api.md) |
| Tenant Audit Trail (Read-Only) | `1` | [reporting-api.md](api/reporting-api.md) |
| **Total Active V1.0 Operations** | **`113`** | [openapi.yaml](api/openapi.yaml) |

---

## 3. Navigation to Phase 5 API Specifications

- **Machine-Readable Contract:** [api/openapi.yaml](api/openapi.yaml) (OpenAPI `3.1.1`)
- **Cross-Cutting Conventions:** [api/api-conventions.md](api/api-conventions.md) | [api/error-catalog.md](api/error-catalog.md) | [api/api-traceability.md](api/api-traceability.md) (`51/51` Initial FRs)
- **Domain Specs:** [Authentication](api/authentication-api.md) | [School Config](api/school-configuration-api.md) | [Academic Structure](api/academic-structure-api.md) | [Teachers & Principal](api/teacher-management-api.md) | [Assignments & Rules](api/teaching-assignment-api.md) | [Scheduling / Generation](api/scheduling-api.md) | [Timetable & Publication](api/timetable-api.md) | [Reporting & Exports](api/reporting-api.md)
- **Security Architecture Companion:** [08-security.md](08-security.md)
- **Diagrams:** [API Request Lifecycle](diagrams/api-request-lifecycle.md) | [Session Auth Sequence](diagrams/session-authentication-sequence.md) | [Tenant AuthZ Flow](diagrams/tenant-authorization-flow.md) | [CSRF Flow](diagrams/csrf-flow.md) | [Generation API Sequence](diagrams/generation-api-sequence.md) | [Trust Boundaries](diagrams/security-trust-boundaries.md)

---

## 4. Excluded Future / Deferred Capabilities (NOT in Active V1.0 OpenAPI Spec)
- Academic year rollover (`FR-007`), holidays (`FR-010`), multiple shifts (`FR-011`)
- Triple-period blocks (`FR-027`), room/lab types & room scheduling (`FR-029`, `FR-052`, `FR-067`)
- Substitution eligibility & absence cover (`FR-035`, `FR-065`), team teaching (`FR-039`), combined/split classes (`FR-066`)
- Partial/minimum-change regeneration (`FR-050`), client undo/redo history API (`FR-055`)
- Excel templates & bulk imports (`FR-058`, `FR-059`, import portion of `FR-060`), extended analytical Excel exports (`FR-062`)
- Alternating weeks/exams/i18n/AI/Razorpay billing (`FR-068`–`FR-072`)

---

## 5. Pending Contract Decisions
- **`OQ-017`:** Password recovery email sender provider (API endpoint contract defined; stub/outbox delivery until provider selected).
- **`OQ-019`:** PDF rendering library (`/exports/pdf` marked conditional; returns `503 EXPORT_PDF_UNAVAILABLE` if disabled).
- **`OQ-011`:** Default wall-time budget presets (`FAST`/`BALANCED`/`THOROUGH`) remain unbenchmarked placeholders pending `BM-01`–`BM-06`.
