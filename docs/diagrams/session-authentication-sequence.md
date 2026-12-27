# Diagram: Session Authentication Sequence

**Document Status:** `PROPOSED` (Phase 5)

## 1. Purpose
Shows login, session fixation rotation, `HttpOnly` cookie storage, authenticated request resolution, and logout invalidation using Spring Session JDBC.

## 2. Mermaid Diagram

```mermaid
sequenceDiagram
    actor Principal
    participant SPA as React SPA
    participant Sec as Spring Security
    participant Auth as AuthenticationService
    participant DB as PostgreSQL (spring_session)

    Principal->>SPA: Enter email & password
    SPA->>Sec: POST /api/v1/auth/login (X-XSRF-TOKEN)
    Sec->>Auth: Verify credentials (Argon2id)
    Auth->>DB: Load user + active school_memberships
    alt Valid & active
        Sec->>DB: Rotate session ID & persist spring_session
        Sec-->>SPA: 200 OK (Set-Cookie JSESSIONID HttpOnly, new XSRF-TOKEN)
        SPA->>Sec: GET /api/v1/school (browser auto-sends HttpOnly cookie)
        Sec->>DB: Validate session + active membership
        Sec-->>SPA: 200 OK (SchoolProfileDto)
    else Invalid / disabled
        Sec-->>SPA: 401 INVALID_CREDENTIALS (generic message)
    end
    Principal->>SPA: Click Logout
    SPA->>Sec: POST /api/v1/auth/logout (X-XSRF-TOKEN)
    Sec->>DB: Delete session row
    Sec-->>SPA: 204 No Content (clear cookies)
```

## 3. Walkthrough
1. Login submits credentials with valid CSRF token.
2. Backend checks Argon2id hash and active membership; failures return uniform `401`.
3. Success rotates `JSESSIONID` (fixation protection), marks it `HttpOnly` (`Secure` in prod, `SameSite=Lax`), refreshes `XSRF-TOKEN`, and stores state in `spring_session`.
4. Logout deletes the server session row immediately and clears browser cookies.

## 4. Component Responsibilities
- **Browser cookie jar:** Holds `JSESSIONID` invisibly from JavaScript.
- **Spring Security + JDBC Session:** Owns session rotation, expiry, and revocation.

## 5. Failure Behavior
- Expired/revoked session returns `401 SESSION_EXPIRED`; SPA redirects to login without losing awareness of background jobs.

## 6. Key Engineering Decisions
- Server-side sessions avoid JWT `localStorage` XSS exfiltration and allow instant revocation (`OQ-015`).

## 7. Interview Explanation
*"JS never touches the session ID. `HttpOnly` cookies live in the browser jar, rotate on login, back onto PostgreSQL via Spring Session JDBC, and vanish immediately on logout or password reset."*
