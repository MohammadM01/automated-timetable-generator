# Authentication, Session & Membership API — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design — Server-Side Sessions via Spring Session JDBC; **No JWTs**)  
**Base Path:** `/api/v1` | **OpenAPI:** [openapi.yaml](openapi.yaml)

---

## 1. Endpoint Summary (`10` Operations)

| Method | Path | `operationId` | Auth | CSRF | Owning Service | DB Records | FR / AC |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `GET` | `/auth/csrf` | `getCsrfToken` | Anonymous | No | Spring Security `CsrfCookieFilter` | None | `AC-031` |
| `POST` | `/auth/register` | `registerSchoolWithPrincipal` | Anonymous | **Yes** | `RegistrationService` | `users`, `schools`, `school_settings`, `school_memberships`, `teachers` | `FR-001`, `AC-001` |
| `POST` | `/auth/login` | `login` | Anonymous | **Yes** | `AuthenticationService` | `users`, `school_memberships`, `spring_session`, `audit_events` | `FR-002`, `AC-031` |
| `POST` | `/auth/logout` | `logout` | Authenticated | **Yes** | Spring Security logout handler | `spring_session`, `audit_events` | `FR-002`, `AC-031` |
| `GET` | `/auth/me` | `getCurrentUser` | Authenticated | No | `CurrentUserProvider` + `TenantContextResolver` | `users`, `school_memberships`, `schools` | `FR-002`, `FR-005` |
| `POST` | `/auth/password-recovery` | `requestPasswordRecovery` | Anonymous | **Yes** | `PasswordRecoveryService` | `password_reset_tokens` (hash only!) | `FR-003`, `AC-023` |
| `POST` | `/auth/password-reset` | `confirmPasswordReset` | Anonymous | **Yes** | `PasswordRecoveryService` | `users`, `password_reset_tokens`, `spring_session` | `FR-003`, `AC-023` |
| `GET` | `/schools/current/membership` | `getCurrentMembership` | `PRINCIPAL` | No | `SchoolMembershipService` | `school_memberships` | `FR-005`, `AC-001` |
| `GET` | `/schools/current/sessions` | `listMySessions` | Authenticated | No | `SessionManagementService` | `spring_session` (projected refs!) | `FR-002` |
| `DELETE` | `/schools/current/sessions/{sessionRef}` | `revokeMySession` | Authenticated | **Yes** | `SessionManagementService` | `spring_session`, `audit_events` | `FR-002`, `AC-031` |

---

## 2. Atomic Onboarding (`POST /api/v1/auth/register`)
Inside **one** ACID transaction (`READ COMMITTED`):
1. Normalize email (`lower(trim(email))`); check uniqueness (`uq_users_email_lower`) → **`409 DUPLICATE_RESOURCE`** without creating an orphan school! *(Mitigates partial onboarding failure.)*
2. Hash password via `Argon2id` (or bcrypt cost `12` via Spring Security `DelegatingPasswordEncoder` — never custom crypto!).
3. Insert `users`, `schools` (`scheduling_config_revision = 0`), `school_settings`, `school_memberships` (`role = PRINCIPAL`, `status = ACTIVE`), and optional principal `teachers` profile (`is_principal_profile = true`, `teaching_enabled = false` by default per `BR-003`).
4. Authenticate session cleanly (rotate session ID + refresh `XSRF-TOKEN` cookie), record `SCHOOL_REGISTERED` audit event, return **`201 Created`** + `Location: /api/v1/auth/me`.

### Synthetic Example
**Request:**
```json
{
  "schoolName": "Sunrise Model School",
  "timezone": "Asia/Kolkata",
  "principalName": "Sample Principal",
  "email": "principal@example.edu",
  "password": "ExampleStrongPassword!123"
}
```
**Response (`201 Created`):**
```json
{
  "userId": "0193a8d0-0001-7000-8000-000000000001",
  "email": "principal@example.edu",
  "fullName": "Sample Principal",
  "membership": {
    "membershipId": "0193a8d0-0002-7000-8000-000000000001",
    "schoolId": "0193a8d0-0003-7000-8000-000000000001",
    "schoolName": "Sunrise Model School",
    "role": "PRINCIPAL",
    "status": "ACTIVE"
  }
}
```

---

## 3. Anti-Enumeration & Security Rules
- **Login failure (`401 INVALID_CREDENTIALS`):** Identical message whether email doesn't exist, password mismatches, or account is disabled.
- **Password recovery (`202 Accepted`):** Always returns `{ "message": "If an account exists for that email, a reset link will be sent." }`. Reset tokens are hashed (SHA-256) in `password_reset_tokens`, single-use, expiring (proposed default `30 min`). Redeeming updates password and invalidates **all** active sessions for that user. Email provider remains open per `OQ-017`.
- **Sessions list (`GET /schools/current/sessions`):** Projects opaque `sessionRef` UUIDs — **never** exposes raw `JSESSIONID` session tokens.
- **Planned Tests:** `API-IT-001`–`007`, `SEC-IT-001`–`009`.
