# Identity & Access Module LLD — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design — Illustrative Java Signatures Only)  
**Module:** `identity` | **Owned Tables:** `users`, `school_memberships`, `password_reset_tokens` (+ Spring Session JDBC `spring_session`, `spring_session_attributes`)

---

## 1. Key Responsibilities
- Atomic principal + school onboarding (no orphan schools).
- Server-side session authentication via Spring Security (`OQ-015`: `HttpOnly`, `Secure` in prod, `SameSite`, CSRF, session fixation rotation, logout invalidation, expiration).
- Authoritative `TenantContext` establishment from PostgreSQL `school_memberships` (**never** from client `schoolId`, `BR-002`).
- Immediate revocation when `school_memberships.is_active = false`.
- Abstracted password recovery (`NotificationSender` port; email provider deferred per `OQ-017`).
- Background workers **never** inherit HTTP session `TenantContext` — they build an explicit scoped `WorkerTenantContext(schoolId, jobId)` directly from the claimed job row!

---

## 2. Core Classes & Representative Signatures

```java
// Current authenticated identity (immutable record, never exposes passwordHash)
public record CurrentUser(UUID userId, String displayName, boolean active) {}

// Authoritative request tenant boundary (resolved strictly from DB membership)
public record TenantContext(SchoolId schoolId, UUID userId, MemberRole role, TeacherId optionalTeacherId) {}

public interface CurrentUserProvider {
    CurrentUser requireCurrentUser();
}

public interface TenantContextResolver {
    TenantContext resolveForCurrentRequest(); // reads active school_memberships in DB
}

public class RegistrationService {
    // TX: READ COMMITTED — creates user + school (via port) + settings + PRINCIPAL membership + audit
    public RegistrationResult registerSchoolWithPrincipal(RegisterSchoolCommand cmd);
}

public class SchoolMembershipService {
    public Optional<SchoolMembership> findActiveMembership(UUID userId, SchoolId schoolId);
    public void revokeMembership(TenantContext ctx, UUID membershipId); // marks inactive + audit
}

public class SchoolAuthorizationService {
    public void requirePrincipal(TenantContext ctx, SchoolId targetSchoolId);
}

public class PasswordRecoveryService {
    public void requestReset(String email); // always returns void/generic 202 (no email enumeration!)
    public void confirmReset(String rawToken, String newPassword); // SHA-256 hash lookup, single-use, invalidates sessions
}
```

| Class | Preconditions | Postconditions / Failures | TX | Thread Safety | Req Links |
| --- | --- | --- | --- | --- | --- |
| `RegistrationService` | Unique normalized email, valid password/timezone | Creates school + settings + principal link atomically; `409` on duplicate email | `READ COMMITTED` | Stateless singleton | `FR-001`, `AC-001` |
| `TenantContextResolver` | Authenticated `SecurityContext` | Verifies `users.is_active` AND `school_memberships.is_active`; else `403` | Read-only | Request-scoped immutable value | `FR-005`, `BR-002` |
| `SchoolAuthorizationService` | Valid `TenantContext` | Rejects mismatched `targetSchoolId` (`403`/`404`) + emits `AUTH_TENANT_DENIED` audit (`REQUIRES_NEW`) | Caller / `REQUIRES_NEW` on denial | Stateless | `FR-005`, `NFR-003` |
| `PasswordRecoveryService` | Valid email / token | Stores only SHA-256 hash; burns token + invalidates active sessions on reset | `READ COMMITTED` | Stateless | `FR-003`, `AC-023` |

---

## 3. Critical Security Design Details
- **Reuse Spring Security directly:** Use `PasswordEncoder` (`Argon2PasswordEncoder` or `BCryptPasswordEncoder`), `SecurityFilterChain` default-deny, `CookieCsrfTokenRepository` / header CSRF protection, and `SessionFixationProtectionStrategy` (`changeSessionId` / `migrateSession`). Do **not** build custom crypto or custom token parsers.
- **Identity vs. Teacher:** A `Teacher` has a nullable `user_id` and needs zero login account; a non-teaching principal has `SchoolMembership.teacherId = null` (`BR-003`).
- **Testing Strategy:** Unit tests for reset-token expiry/hash mismatch; Spring Security `@WebMvcTest`/Testcontainers tests verifying `HttpOnly`/`SameSite`/CSRF/fixation rotation, immediate logout, revoked membership `403`, and cross-tenant denial (`AC-001`, `AC-031`, `DB-IT-003`, `DB-IT-029`).

---

## Related Documentation
- [Authentication Flow Diagram](../diagrams/authentication-flow.md)
- [Multi-Tenancy & RLS](../database/tenant-isolation.md)
