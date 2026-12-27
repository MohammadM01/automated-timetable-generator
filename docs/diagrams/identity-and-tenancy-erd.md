# ER Diagram: Identity, Tenancy & Audit

**Document Status:** `PROPOSED` (Phase 3 Design)

## 1. Purpose
Details global identity (`users`), tenant root (`schools`), authorization bridge (`school_memberships`), optional link to `teachers`, token recovery, tenant settings/assets, and append-only `audit_events`.

## 2. Mermaid Diagram

```mermaid
erDiagram
    users {
        uuid id PK
        varchar email UK
        varchar password_hash
        boolean is_active
        bigint version_lock
    }
    password_reset_tokens {
        uuid id PK
        uuid user_id FK
        varchar token_hash UK
        timestamptz expires_at
        timestamptz used_at
    }
    schools {
        uuid id PK
        varchar name
        varchar timezone
        varchar status
        bigint scheduling_config_revision
        bigint version_lock
    }
    school_settings {
        uuid school_id PK,FK
        varchar unused_slot_policy
        boolean break_resets_consecutive
        smallint max_active_generation_jobs
        integer default_time_budget_seconds
    }
    school_assets {
        uuid id PK
        uuid school_id FK
        varchar asset_type
        varchar storage_key
        varchar content_type
        integer file_size_bytes
    }
    school_memberships {
        uuid id PK
        uuid school_id FK
        uuid user_id FK
        varchar role
        uuid teacher_id FK
        boolean is_active
    }
    teachers {
        uuid id PK
        uuid school_id FK
        varchar display_name
        uuid user_id FK
        boolean is_principal_profile
    }
    audit_events {
        uuid id PK
        uuid school_id FK
        uuid actor_user_id
        varchar action
        varchar entity_type
        uuid entity_id
        varchar correlation_id
        timestamptz occurred_at
    }

    users ||--o{ password_reset_tokens : requests
    users ||--o{ school_memberships : belongs_to
    schools ||--o{ school_memberships : grants
    schools ||--|| school_settings : has
    schools ||--o{ school_assets : stores
    schools ||--o{ teachers : employs
    schools ||--o{ audit_events : audits
    teachers |o--o| school_memberships : optionally_linked
    users |o--o{ teachers : optional_login
```

## 3. Keys, Cardinalities & Integrity
- **Optionality:** `teachers` do **not** require `users` login accounts (`user_id` nullable). `school_memberships.teacher_id` is nullable so a principal teaching `0` periods has no teacher link.
- **M:N resolved:** `users` ↔ `schools` via `school_memberships` (`UNIQUE (school_id, user_id)`).
- **Pre-tenant audit:** `audit_events.school_id` is nullable to capture anonymous failed logins.
- **Framework-managed (omitted from ERD):** `spring_session` and `spring_session_attributes` (Spring Session JDBC).

## 4. Example Data Flow
Atomic registration inserts `users` + `schools` + `school_settings` + `school_memberships (role='PRINCIPAL')` + `audit_events` in one transaction — zero orphan schools.

## 5. Common Interview Questions
- **Why keep `school_settings` separate from `schools`?** Separates cosmetic school updates (address/contact) from scheduling-relevant policies (`unused_slot_policy`, `break_resets_consecutive`).
- **Why never store raw password reset tokens?** Store only SHA-256 `token_hash` so a read-only DB leak cannot hijack accounts.
