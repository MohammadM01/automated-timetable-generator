# Diagram: Tenant Authorization Flow

**Document Status:** `PROPOSED` (Phase 5)

## 1. Purpose
Shows how every request derives `schoolId` strictly from authenticated server-side database membership (`BR-002`) and blocks cross-tenant IDOR/BOLA probes.

## 2. Mermaid Diagram

```mermaid
flowchart TD
    Req["Authenticated Request (e.g., GET /teachers/ID_B)"] --> User["Extract userId from Server Session"]
    User --> Mem["Query school_memberships WHERE user_id = ? AND status = ACTIVE"]
    Mem --> Active{"Active PRINCIPAL membership?"}
    Active -- "No" --> Deny403["403 ACCESS_DENIED + Audit"]
    Active -- "Yes" --> Ctx["Build immutable TenantContext (schoolId = School A)"]
    Ctx --> Ignore["Ignore any client-supplied schoolId / tenantId!"]
    Ignore --> Query["SELECT ... WHERE school_id = School A AND id = ID_B"]
    Query --> Found{"Row returned?"}
    Found -- "No (absent OR School B!)" --> NotFound["404 RESOURCE_NOT_FOUND + WARN Audit"]
    Found -- "Yes" --> Ok["200 OK (School A DTO)"]
```

## 3. Walkthrough
1. `userId` comes strictly from the verified server session.
2. Active `school_memberships` confirms `role = PRINCIPAL` and resolves authoritative `schoolId` (`School A`).
3. Client-supplied `schoolId` fields/headers/query params are ignored.
4. Tenant-scoped query filters by `school_id = School A`; foreign UUIDs return `404` indistinguishable from missing records.

## 4. Component Responsibilities
- **`TenantContextResolver`:** Authoritative resolver (no HTTP header trust!).
- **Repositories + Composite FKs:** Enforce `school_id` in queries and PostgreSQL schema.

## 5. Failure Behavior
- Revoked membership → `403`; foreign tenant ID → `404` + `REQUIRES_NEW` audit row.

## 6. Key Engineering Decisions
- Returning `404` instead of `403` for cross-school UUIDs avoids confirming existence across tenants.
- PostgreSQL RLS remains a planned additional defense layer prior to external pilots (`OQ-016`).

## 7. Interview Explanation
*"UUIDs are never our security boundary. Every query scopes by the server-derived `schoolId` from `school_memberships`, backed by composite `(school_id, id)` foreign keys, returning `404` on cross-school probes."*
