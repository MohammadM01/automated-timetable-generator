# Diagram: SPA CSRF Token Lifecycle

**Document Status:** `PROPOSED` (Phase 5)

## 1. Purpose
Illustrates Spring Security 6.x SPA CSRF handling using `CookieCsrfTokenRepository.withHttpOnlyFalse()`, `SpaCsrfTokenRequestHandler`, and `CsrfCookieFilter`.

## 2. Mermaid Diagram

```mermaid
sequenceDiagram
    participant SPA as React SPA (Axios)
    participant Filter as CsrfCookieFilter + Handler
    participant Repo as CookieCsrfTokenRepository

    SPA->>Filter: GET /api/v1/auth/csrf
    Filter->>Repo: Load/generate deferred token
    Repo-->>SPA: Set-Cookie: XSRF-TOKEN=T1 (HttpOnly=false, SameSite=Lax)
    Note over SPA: JS reads ONLY XSRF-TOKEN (NEVER JSESSIONID!)
    SPA->>Filter: POST /api/v1/teachers (Cookie: JSESSIONID + XSRF-TOKEN=T1, Header: X-XSRF-TOKEN=T1)
    Filter->>Filter: SpaCsrfTokenRequestHandler validates header T1 == cookie T1
    alt Match
        Filter-->>SPA: Proceed to controller (201 Created)
    else Missing / Mismatch
        Filter-->>SPA: 403 CSRF_TOKEN_INVALID
        SPA->>Filter: GET /api/v1/auth/csrf (single retry max)
    end
```

## 3. Walkthrough
1. On startup (or refresh), SPA calls `GET /api/v1/auth/csrf` which forces deferred token creation via `CsrfCookieFilter`.
2. Backend sets `XSRF-TOKEN` (`HttpOnly=false`, `SameSite=Lax`, `Secure` in prod).
3. Axios attaches `X-XSRF-TOKEN` on every state-changing request (`POST`, `PUT`, `PATCH`, `DELETE`).
4. `SpaCsrfTokenRequestHandler` evaluates the raw SPA header token while keeping BREACH XOR protection for server-rendered tokens.
5. On `403 CSRF_TOKEN_INVALID`, Axios refreshes the token and retries **at most once**.

## 4. Component Responsibilities
- **`XSRF-TOKEN`:** Readable strictly to echo in custom header (cannot authenticate alone!).
- **`JSESSIONID`:** Remains `HttpOnly=true` forever (invisible to JS!).

## 5. Failure Behavior
- Cross-origin malicious form cannot read `XSRF-TOKEN` or set `X-XSRF-TOKEN` header → blocked with `403`.

## 6. Key Engineering Decisions
- Never disable CSRF just because the UI is React.

## 7. Interview Explanation
*"We keep the real session cookie `HttpOnly`, and expose only the CSRF cookie so Axios echoes it in `X-XSRF-TOKEN`. Spring's `SpaCsrfTokenRequestHandler` handles deferred loading and BREACH protection cleanly."*
