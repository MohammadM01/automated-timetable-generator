# Authentication, Sessions, CSRF & CORS — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design — Verified Against Official Spring Security 6.x SPA Guidance)

---

## 1. Password Hashing & Credential Policy
- **Algorithm:** **`Argon2id`** via Spring Security `DelegatingPasswordEncoder` (using Bouncy Castle when added — zero custom crypto!), falling back to bcrypt (`cost = 12`) only if runtime CPU/RAM profiling warrants it.
- **Proposed Policy Defaults (Configurable):** Minimum `12` chars, max `128` chars (supports passphrases; prevents bcrypt/DoS huge inputs!), check against small common-password blocklist later.
- **Reset Tokens (`FR-003`):** `>= 256`-bit CSPRNG token; store **only SHA-256 hash** in `password_reset_tokens`; proposed TTL `30 min`; single-use; redeeming invalidates **all** active sessions for that user. Email provider deferred (`OQ-017`).

---

## 2. Server-Side Sessions (Spring Session JDBC)
- **Why Sessions (Not JWTs):** Instant logout/revocation, zero token-in-`localStorage` XSS exfiltration, built-in fixation rotation, simple CSRF defense (`OQ-015`).
- **Session Storage:** `spring_session` + `spring_session_attributes` (framework-managed JDBC tables; surviving restarts and allowing horizontal API scaling later!).
- **Cookie Name Consistency (`SESSION` vs. `JSESSIONID`):** Spring Session JDBC **defaults to cookie name `SESSION`** (overriding Tomcat's `JSESSIONID` default). To match [openapi.yaml](../api/openapi.yaml), implementation **must explicitly configure** `DefaultCookieSerializer.setCookieName("JSESSIONID")` (never relying on `server.servlet.session.cookie.name` alone!).
- **Spring Security Generation Note (Verify at Scaffold Time):** Spring Boot `3.5.x` (Security `6.x`) reached OSS EOL in June 2026 and `4.0.x` reaches OSS EOL Dec 31, 2026; target a supported Spring Boot `4.1.x`/`4.2.x` line (Spring Security `7.x`, Java 21 LTS compatible) and verify the exact `.csrf(...)` SPA DSL at scaffold time.
- **Proposed Timeouts (Configurable — NOT finalized guarantees):** Idle timeout `30 min`; absolute max lifetime `12 h`.
- **Session Fixation Protection:** Spring Security `sessionFixation().changeSessionId()` on every login/registration.
- **Membership Revocation:** Request filter verifies active `school_memberships` status from PostgreSQL on every request (bounded short TTL optional only if measured — revoked access fails immediately with `403`!).
- **Concurrent Sessions:** Multiple principal tabs/devices allowed (proposed soft cap `5` active sessions; oldest evicted or viewable/revocable via `/schools/current/sessions`).

### Cookie Attributes (Dev vs. Production)

| Cookie | Attribute | Local Dev (`localhost`) | Production (HTTPS) | Purpose |
| --- | --- | --- | --- | --- |
| `JSESSIONID` | `HttpOnly` | **`true`** | **`true`** | Blocks JavaScript / XSS theft |
| `JSESSIONID` | `Secure` | `false` *(HTTP dev proxy)* | **`true`** | HTTPS transport only |
| `JSESSIONID` | `SameSite` | `Lax` | `Lax` | Cross-site POST defense |
| `JSESSIONID` | `Path` | `/` | `/` | Full app scope |
| `XSRF-TOKEN` | `HttpOnly` | `false` *(intentional!)* | `false` *(intentional!)* | JS-readable **only** for SPA header echo |
| `XSRF-TOKEN` | `Secure` | `false` | **`true`** | HTTPS only in prod |
| `XSRF-TOKEN` | `SameSite` | `Lax` | `Lax` | Same-site scoping |

---

## 3. Spring Security SPA CSRF Lifecycle
*(Verified against official Spring Security 6.x SPA documentation: deferred CSRF tokens + `XorCsrfTokenRequestAttributeHandler` BREACH masking break naive JS cookie echoing unless configured properly!)*

1. **Configuration:**
   - `CookieCsrfTokenRepository.withHttpOnlyFalse()` (writes `XSRF-TOKEN`).
   - **`SpaCsrfTokenRequestHandler`** (delegates BREACH masking to `XorCsrfTokenRequestAttributeHandler` when rendering server-side, while resolving raw SPA header value `X-XSRF-TOKEN` when present).
   - **`CsrfCookieFilter`** (`OncePerRequestFilter` after `BasicAuthenticationFilter`) invoking `csrfToken.getToken()` so deferred tokens actually emit the `XSRF-TOKEN` cookie!
   - *(Note: On future Spring Security 7+, verify whether the `.csrf(csrf -> csrf.spa())` shortcut replaces manual wiring.)*
2. **Flow:**
   - Frontend loads → calls `GET /api/v1/auth/csrf` (or first safe GET) → receives `XSRF-TOKEN` cookie.
   - Axios interceptor reads `XSRF-TOKEN` cookie (`withCredentials: true`) and attaches `X-XSRF-TOKEN` on every `POST`, `PUT`, `PATCH`, `DELETE`.
   - Login/registration/logout **rotates** both `JSESSIONID` and `XSRF-TOKEN` — Axios automatically picks up the fresh cookie!
   - Expired session / `403 CSRF_TOKEN_INVALID`: Axios calls `GET /api/v1/auth/csrf` and retries the request **at most once** (never infinite loops!).
   - **CSRF is NEVER disabled** solely because the frontend is React.

---

## 4. Same-Origin Topology & CORS Policy
- **Preferred Architecture:** **Same-origin deployment** (SPA assets and `/api/v1/*` served behind one origin via reverse proxy / Vite dev proxy `/api -> http://localhost:8080`). No CORS headers needed!
- **If Cross-Origin Ever Required:** Explicit allowlisted exact origin(s) via configuration property (`https://app.ism-timetables.example`), `allowCredentials = true`, exact methods (`GET,POST,PUT,PATCH,DELETE,OPTIONS`), explicit headers (`Content-Type,X-XSRF-TOKEN,If-Match,Idempotency-Key,X-Correlation-Id`).
- **Forbidden:** `Access-Control-Allow-Origin: *` combined with `Access-Control-Allow-Credentials: true` or echoing arbitrary `Origin` headers!
