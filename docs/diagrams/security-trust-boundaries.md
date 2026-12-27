# Diagram: Security Trust Boundaries

**Document Status:** `PROPOSED` (Phase 5)

## 1. Purpose
Maps all 10 trust boundaries across browser, SPA, Spring Security, modular monolith, PostgreSQL, background worker, native OR-Tools JNI runtime, file/export processing, and deferred external integrations.

## 2. Mermaid Diagram

```mermaid
flowchart TB
    subgraph TB1["Untrusted Client Zone"]
        Browser["Web Browser"]
        SPA["React SPA (Zod UX Only)"]
    end

    subgraph TB2["Public Edge / Transport"]
        Proxy["Reverse Proxy (HTTPS, HSTS, CSP)"]
    end

    subgraph TB3["Spring Boot Modular Monolith"]
        Sec["Spring Security (Session, CSRF, RateLimit)"]
        Tenant["TenantContextResolver (DB Membership)"]
        Mods["Domain Modules (DTO Validation, AuthZ)"]
        Worker["Background Worker (WorkerTenantContext)"]
        Exp["Export / Upload Processors (Magic Bytes, Formula Escape)"]
    end

    subgraph TB4["Native Execution Boundary"]
        JNI["OR-Tools CP-SAT Native C++ (JNI, Preset Caps)"]
    end

    subgraph TB5["Persistence Boundary"]
        PG[("PostgreSQL (Composite FKs, Append-Only Trigger, Future RLS)")]
    end

    subgraph TB6["Deferred External Providers (V2.0 / OQ-017)"]
        Ext["SMTP Email / Razorpay Webhooks"]
    end

    Browser --> SPA
    SPA -->|"HTTPS + Cookie + X-XSRF-TOKEN"| Proxy
    Proxy --> Sec
    Sec --> Tenant
    Tenant --> Mods
    Mods --> PG
    Mods --> Exp
    Worker --> PG
    Worker -->|"Read-only CancellationToken"| JNI
    Mods -.->|"Future Verified Adapter"| Ext
```

## 3. Walkthrough
- Data crossing **Client → Edge** is untrusted (validated strictly by Spring Security + Bean Validation + DTOs).
- Data crossing **Edge → Modules** must pass session, CSRF, rate limits, and DB-backed `TenantContext`.
- **Worker → Native JNI** crosses managed JVM into off-heap C++ memory (protected by preset bounds, lease expiry, and independent validator!).
- **Modules → PostgreSQL** enforces composite tenant FKs, constraints, and append-only audit/snapshot triggers.
- **SPA never talks directly to PostgreSQL or native runtime.**

## 4. Component Responsibilities
- Every boundary has an explicit validation, isolation, and failure-containment control (`THR-01`–`THR-16`).

## 5. Failure Behavior
- Compromised browser input stops at DTO/authZ; native OOM/crash triggers lease expiry without corrupting published data; future external webhook failures never bypass signature checks.

## 6. Key Engineering Decisions
- Isolating native JNI behind `SchedulingEngine` keeps future standalone worker extraction clean (`ADR-0003`, `ADR-0004`).

## 7. Interview Explanation
*"We draw trust boundaries explicitly around the browser, reverse proxy, Spring Security, managed domain modules, native C++ OR-Tools JNI, PostgreSQL, and future webhooks — placing concrete controls on every crossing."*
