# Diagram: Complete API Request Lifecycle

**Document Status:** `PROPOSED` (Phase 5)

## 1. Purpose
Traces every HTTP request from the browser through the Spring Boot modular monolith filter chain, authorization checks, validation, service transaction, persistence, and RFC 9457 error handling.

## 2. Mermaid Diagram

```mermaid
flowchart LR
    Browser["Web Browser (React SPA)"] -->|"HTTPS + Cookie + X-XSRF-TOKEN"| Edge["Reverse Proxy / Security Headers"]
    Edge --> Corr["CorrelationId & RateLimit Filter"]
    Corr --> Sec["Spring Security (Session + CSRF)"]
    Sec --> Tenant["TenantContextResolver (DB Membership)"]
    Tenant --> Ctrl["Module Controller + Bean Validation"]
    Ctrl --> Svc["Application Service (Short TX)"]
    Svc --> DB[("PostgreSQL")]
    Ctrl -->|"Error"| Advice["RFC 9457 ProblemDetail Handler"]
    Advice --> Browser
    Svc -->|"DTO Response"| Browser
```

## 3. Walkthrough
1. React sends `/api/v1/*` with `HttpOnly` `JSESSIONID` cookie and `X-XSRF-TOKEN` header on mutations.
2. Reverse proxy / headers filter applies `CSP`, `HSTS`, `nosniff`, `DENY`, `no-store`.
3. Correlation ID attaches UUIDv7 for log tracing; token-bucket filter enforces rate limits (`429`).
4. Spring Security validates session (`spring_session`) and CSRF token (`401` / `403`).
5. `TenantContextResolver` queries active `school_memberships` (`BR-002`).
6. Controller validates DTO (`400`/`422`), invokes transactional service (`If-Match` / `FOR UPDATE`), maps response DTO — or routes exceptions through RFC 9457 `ProblemDetail`.

## 4. Component Responsibilities
- **Filters:** Transport safety, correlation, rate limiting, auth, CSRF, tenant resolution.
- **Controller:** Thin boundary mapping DTOs only (zero JPA entities).
- **Service:** Business rules, locks, audit, short DB transactions.

## 5. Failure Behavior
- Rate hit → `429` + `Retry-After`; bad session → `401`; bad CSRF/membership → `403`; stale ETag → `412`; conflict → `409`; invalid payload → `422`; unexpected fault → safe `500` + `correlationId`.

## 6. Key Engineering Decisions
- Same-origin reverse proxy eliminates unnecessary CORS complexity.
- Frontend never connects directly to PostgreSQL.

## 7. Interview Explanation
*"Every API request passes correlation, rate limiting, server-side session + CSRF verification, DB-backed tenant resolution, DTO Bean Validation, short transactional services, and a unified RFC 9457 error handler so security never relies on controller memory alone."*
