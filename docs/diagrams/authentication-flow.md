# Diagram: Authentication & Tenant Resolution Flow

**Document Status:** `PROPOSED`

## 1. Purpose
Documents how a principal registers, signs in, and receives strictly authorized tenant-scoped access without ever trusting a client-supplied `schoolId`.

## 2. Mermaid Diagram

```mermaid
sequenceDiagram
    actor Principal
    participant Browser as React SPA
    participant Sec as Spring Security
    participant IAM as Identity Module
    participant DB as PostgreSQL
    participant Aud as Audit Module

    Principal->>Browser: Submit email & password
    Browser->>Sec: POST /api/v1/auth/login (HTTPS)
    Sec->>IAM: Verify credentials
    IAM->>DB: Fetch user by email (normalized)
    DB-->>IAM: User record + password hash
    IAM->>IAM: Verify hash (Argon2id / bcrypt)
    alt Invalid credentials
        IAM->>Aud: Record AUTH_LOGIN_FAILED
        IAM-->>Browser: 401 Unauthorized (generic message)
    else Valid credentials
        IAM->>DB: Fetch active school_memberships
        DB-->>IAM: Authoritative schoolId & role (PRINCIPAL)
        IAM->>Aud: Record AUTH_LOGIN_SUCCEEDED
        IAM-->>Browser: 200 OK (Rotated session ID: HttpOnly, Secure in prod, SameSite + CSRF token per OQ-015)
    end

    Note over Browser,DB: Subsequent Tenant-Scoped Request
    Browser->>Sec: GET /api/v1/teachers (session attached)
    Sec->>IAM: Resolve TenantContext from verified membership
    IAM-->>Sec: schoolId = S-123 (never from client body/query)
    Sec->>DB: SELECT ... WHERE school_id = 'S-123'
    DB-->>Browser: 200 OK (School S-123 teachers only)
```

## 3. Step-by-Step Walkthrough
1. Principal submits credentials over HTTPS.
2. Backend hashes/compares against the stored adaptive password hash.
3. Failed attempts return a generic `401` (preventing email enumeration) and emit an audit event.
4. Valid logins fetch active `school_memberships` from PostgreSQL and issue a secure session/token (`OQ-015`).
5. Every subsequent request derives `TenantContext.schoolId` strictly from the authenticated identity and membership table.

## 4. Component Responsibilities
- **Spring Security:** Filter-chain enforcement, default-deny routing, CSRF/cookie protections, rate limiting.
- **Identity Module:** Password verification, account status checks, membership resolution.
- **Audit Module:** Records login successes/failures and cross-tenant denials without logging passwords/tokens.

## 5. Key Design Decisions
- Never trust client-supplied `schoolId` (`BR-002`).
- Separate `User` account identity from `Teacher` scheduling record so principals can teach zero periods or deactivate staff safely.

## 6. Failure Scenarios
- Brute-force login spam → mitigated by endpoint rate limiting.
- Tampered IDOR request targeting another school's resource ID → denied (`403`/`404`) + audited.
- Disabled account or revoked membership → rejected immediately on session lookup.

## 7. Short Interview Explanation
*"Auth happens in two explicit checks: first who you are via adaptive password hashing, then which school tenant you belong to via PostgreSQL membership rows. We never accept a client-supplied `schoolId` as proof of authorization — every query runs strictly under the server-derived tenant context."*
