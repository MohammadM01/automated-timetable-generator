# Data Dictionary — iSM Timetables (33 Proposed V1.0 Tables)

**Document Status:** `PROPOSED` (Phase 3 Design — Zero Executable SQL Created)  
**Conventions:** `snake_case`; PKs are app-generated `UUIDv7` (`uuid`, `ADR-0007`); timestamps are UTC `timestamptz`; bounded enums use `varchar` + `CHECK`; tenant parents expose `UNIQUE (school_id, id)` (`ADR-0008`).  
**Estimated Cardinality Basis:** `M` = 1 medium school (`22` classes, `44` teachers, `1,096` weekly periods); `100M` = 100 medium schools/year.

*(Note: `spring_session` and `spring_session_attributes` are framework-managed by Spring Session JDBC — not duplicated here.)*

---

## Domain 1: Identity, Tenancy & Audit (7 Tables)

### 1. `users`
- **Module:** `identity` | **Scope:** Global (no `school_id`) | **Lifecycle:** Mutable / soft deactivate | **Card:** `1`–`5` (`M`), `100`–`500` (`100M`)
- **PK:** `id` | **UQ:** `lower(email)` | **Deletes:** `RESTRICT` from memberships | **Idx:** `uq_users_email_lower`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Immutable user account ID |
| `email` | `varchar(254)` | No | — | `UQ lower(email)` | Login identifier (`principal@school.example`) |
| `password_hash` | `varchar(255)` | No | — | `NOT NULL` | Argon2id / bcrypt adaptive hash |
| `display_name` | `varchar(120)` | No | — | `NOT NULL` | UI greeting name |
| `is_active` | `boolean` | No | `true` | `NOT NULL` | Account enabled flag |
| `last_login_at` | `timestamptz` | Yes | `NULL` | — | Security audit timestamp |
| `created_at` | `timestamptz` | No | `now()` | `NOT NULL` | Creation time |
| `updated_at` | `timestamptz` | No | `now()` | `NOT NULL` | Last update time |
| `version_lock` | `bigint` | No | `0` | `@Version` | Optimistic lock |

### 2. `schools`
- **Module:** `schoolconfig` | **Scope:** Tenant Root (`id`) | **Lifecycle:** Active / suspended / closed | **Card:** `1` (`M`), `100` (`100M`)
- **PK:** `id` | **Checks:** `scheduling_config_revision >= 0`, `status IN ('ACTIVE','SUSPENDED','CLOSED')` | **Deletes:** `RESTRICT`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Authoritative tenant ID (`school_id`) |
| `name` | `varchar(200)` | No | — | `NOT NULL` | Official school name |
| `timezone` | `varchar(64)` | No | `'Asia/Kolkata'` | `NOT NULL` | IANA timezone for dates/UI |
| `address` | `text` | Yes | `NULL` | Cosmetic | School postal address |
| `contact_email` | `varchar(254)` | Yes | `NULL` | Cosmetic | Public school office email |
| `status` | `varchar(20)` | No | `'ACTIVE'` | `CHECK` | `ACTIVE`, `SUSPENDED`, `CLOSED` |
| `scheduling_config_revision` | `bigint` | No | `1` | `CHECK >= 0` | Bumped **only** on scheduling-relevant edits (`BR-018`) |
| `created_at` | `timestamptz` | No | `now()` | `NOT NULL` | Onboarding time |
| `updated_at` | `timestamptz` | No | `now()` | `NOT NULL` | Last update |
| `version_lock` | `bigint` | No | `0` | `@Version` | Optimistic lock |

### 3. `school_memberships`
- **Module:** `identity` | **Scope:** `school_id` | **Lifecycle:** Active / revoked | **Card:** `1`–`5` (`M`)
- **PK:** `id` | **FK:** `(user_id) -> users(id) RESTRICT`, `(school_id) -> schools(id) RESTRICT`, `(school_id, teacher_id) -> teachers(school_id, id) SET NULL`
- **UQ:** `(school_id, user_id)` | **Checks:** `role IN ('PRINCIPAL','COORDINATOR','SCHOOL_ADMIN','TEACHER')` | **Idx:** `(user_id) WHERE is_active = true`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Membership ID |
| `school_id` | `uuid` | No | — | `FK`, `UQ` | Authorized tenant |
| `user_id` | `uuid` | No | — | `FK`, `UQ` | Authenticated user |
| `role` | `varchar(30)` | No | `'PRINCIPAL'` | `CHECK` | V1.0 uses `'PRINCIPAL'` |
| `teacher_id` | `uuid` | Yes | `NULL` | `FK (school_id, teacher_id)` | Optional linked teaching profile (`BR-003`) |
| `is_active` | `boolean` | No | `true` | `NOT NULL` | Immediate revocation switch |
| `created_at` | `timestamptz` | No | `now()` | `NOT NULL` | Granted time |
| `revoked_at` | `timestamptz` | Yes | `NULL` | — | Revocation timestamp |

### 4. `password_reset_tokens`
- **Module:** `identity` | **Scope:** Global | **Lifecycle:** Ephemeral (hard delete expired) | **Card:** tiny
- **PK:** `id` | **FK:** `(user_id) -> users(id) CASCADE` | **UQ:** `token_hash`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Token record ID |
| `user_id` | `uuid` | No | — | `FK` | Target user |
| `token_hash` | `varchar(64)` | No | — | `UQ` | SHA-256 hex of raw token (never store raw!) |
| `expires_at` | `timestamptz` | No | — | `NOT NULL` | Expiry instant |
| `used_at` | `timestamptz` | Yes | `NULL` | — | Single-use consumption stamp |
| `created_at` | `timestamptz` | No | `now()` | `NOT NULL` | Issue time |

### 5. `school_settings`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Lifecycle:** 1:1 w/ `schools` | **Card:** `1` (`M`)
- **PK:** `school_id` | **FK:** `(school_id) -> schools(id) CASCADE`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `school_id` | `uuid` | No | — | `PK`, `FK` | Owning school |
| `unused_slot_policy` | `varchar(30)` | No | `'PREFER_END_OF_DAY'` | `CHECK` | `REQUIRE_FULL`, `ALLOW_FREE`, `PREFER_END_OF_DAY` (`OQ-002`) |
| `break_resets_consecutive` | `boolean` | No | `true` | `NOT NULL` | Configurable break reset (`OQ-003`) |
| `max_active_generation_jobs` | `smallint` | No | `1` | `CHECK BETWEEN 1 AND 5` | Per-tenant concurrency cap (`OQ-010`) |
| `default_time_budget_seconds` | `integer` | No | `90` | `CHECK BETWEEN 10 AND 600` | Configurable solve cap (`OQ-011`) |
| `updated_at` | `timestamptz` | No | `now()` | `NOT NULL` | Last update |
| `version_lock` | `bigint` | No | `0` | `@Version` | Optimistic lock |

### 6. `school_assets`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Lifecycle:** Replaced / cleaned | **Card:** `1`–`5` (`M`)
- **PK:** `id` | **FK:** `(school_id) -> schools(id) CASCADE` | **UQ:** `(school_id, id)`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Asset ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant owner |
| `asset_type` | `varchar(20)` | No | `'LOGO'` | `CHECK` | `LOGO` |
| `storage_key` | `varchar(255)` | No | — | `NOT NULL` | Safe tenant-prefixed key (no user path!) |
| `content_type` | `varchar(100)` | No | — | `CHECK` | `image/png`, `image/jpeg` |
| `file_size_bytes` | `integer` | No | — | `CHECK > 0` | Enforced max size |
| `sha256_checksum` | `varchar(64)` | No | — | `NOT NULL` | Integrity check |
| `is_active` | `boolean` | No | `true` | `NOT NULL` | Current logo flag |
| `created_at` | `timestamptz` | No | `now()` | `NOT NULL` | Upload time |

### 7. `audit_events`
- **Module:** `audit` | **Scope:** `school_id` *(nullable for pre-tenant auth)* | **Lifecycle:** Append-only immutable | **Card:** `~2,000/yr` (`M`), `~200k/yr` (`100M`)
- **PK:** `id` | **Check:** `school_id IS NOT NULL OR action LIKE 'AUTH_%'` | **Idx:** `(school_id, occurred_at DESC)`, `(school_id, entity_type, entity_id, occurred_at DESC)`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Event ID |
| `school_id` | `uuid` | Yes | `NULL` | `FK` (optional) | Tenant scope (`NULL` for failed anon login) |
| `actor_user_id` | `uuid` | Yes | `NULL` | — | Acting user UUID (no email PII needed) |
| `action` | `varchar(64)` | No | — | `NOT NULL` | e.g., `TIMETABLE_PUBLISHED`, `CANDIDATE_REVALIDATED` |
| `entity_type` | `varchar(48)` | No | — | `NOT NULL` | e.g., `timetable_version`, `generation_job` |
| `entity_id` | `uuid` | Yes | `NULL` | — | Target record UUID |
| `correlation_id` | `varchar(64)` | No | — | `NOT NULL` | Request trace ID |
| `outcome` | `varchar(20)` | No | `'SUCCESS'` | `CHECK` | `SUCCESS`, `DENIED`, `FAILED` |
| `safe_metadata_jsonb` | `jsonb` | No | `'{}'` | `NOT NULL` | Non-PII, non-secret details |
| `occurred_at` | `timestamptz` | No | `now()` | `NOT NULL` | Event instant |

---

## Domain 2: Academic Calendar (4 Tables)

### 8. `academic_years`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Lifecycle:** Draft → Active → Archived | **Card:** `1–5` (`M`)
- **PK:** `id` | **UQ:** `(school_id, id)`, `(school_id, label)`, partial `(school_id) WHERE is_active = true` | **Check:** `start_date < end_date`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Year ID |
| `school_id` | `uuid` | No | — | `FK`, `UQ` | Tenant |
| `label` | `varchar(32)` | No | — | `UQ (school_id, label)` | `'2026-2027'` |
| `start_date` | `date` | No | — | `CHECK < end_date` | Year start |
| `end_date` | `date` | No | — | `NOT NULL` | Year end |
| `status` | `varchar(20)` | No | `'DRAFT'` | `CHECK` | `DRAFT`, `ACTIVE`, `ARCHIVED` |
| `is_active` | `boolean` | No | `false` | Partial `UQ` | One active year per school |
| `created_at` | `timestamptz` | No | `now()` | `NOT NULL` | Created |
| `version_lock` | `bigint` | No | `0` | `@Version` | Optimistic lock |

### 9. `academic_terms`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `1–3/yr` (`M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id)` | **UQ:** `(school_id, academic_year_id, id)`, `(school_id, academic_year_id, name)` | **Check:** `start_date < end_date`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Term ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Owning year |
| `name` | `varchar(64)` | No | — | `UQ` | `'Term 1'` |
| `start_date` | `date` | No | — | `CHECK < end_date` | Term start |
| `end_date` | `date` | No | — | `NOT NULL` | Term end |
| `sort_order` | `smallint` | No | `1` | `CHECK > 0` | Display order |

### 10. `working_day_layouts`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `7/yr` (`M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id)` | **UQ:** `(school_id, academic_year_id, id)`, `(school_id, academic_year_id, day_of_week)` | **Check:** `day_of_week BETWEEN 1 AND 7` (ISO Mon=1..Sun=7), `period_count >= 0`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Day layout ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Owning year |
| `day_of_week` | `smallint` | No | — | `CHECK 1..7` | ISO weekday (Mon=1 .. Sun=7) |
| `is_working_day` | `boolean` | No | `true` | `NOT NULL` | Working flag |
| `teaching_period_count` | `smallint` | No | `0` | `CHECK >= 0` | e.g., Mon=`9`, Fri=`5`, Sat=`6` |

### 11. `time_slots`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `~50–70/yr` (`M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id, working_day_layout_id)` | **UQ:** `(school_id, academic_year_id, id)`, `(school_id, academic_year_id, working_day_layout_id, sequence_no)`
- **Check:** `start_time < end_time`, `slot_type IN ('TEACHING','BREAK','ASSEMBLY','BLOCKED')`, `teaching_sequence_no` non-null iff `TEACHING` | **GiST:** `ex_time_slots_no_overlap`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Logical slot ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Owning year |
| `working_day_layout_id` | `uuid` | No | — | `FK` | Weekday row |
| `sequence_no` | `smallint` | No | — | `CHECK > 0`, `UQ` | Overall daily order (incl. breaks) |
| `teaching_sequence_no` | `smallint` | Yes | `NULL` | `CHECK` | Teaching index (`1..N`, `NULL` for breaks) |
| `label` | `varchar(40)` | No | — | `NOT NULL` | `'P1'`, `'Recess'`, `'Assembly'` |
| `slot_type` | `varchar(16)` | No | — | `CHECK` | `TEACHING`, `BREAK`, `ASSEMBLY`, `BLOCKED` |
| `start_time` | `time` | No | — | `CHECK < end_time` | Local wall-clock start (`09:00`) |
| `end_time` | `time` | No | — | `NOT NULL` | Local wall-clock end (`09:45`) |
| `break_group_no` | `smallint` | No | `1` | `CHECK > 0` | Increments after every break/assembly — **blocks cannot cross differing `break_group_no`!** |

---

## Domain 3: Academic Structure (7 Tables)

### 12. `standards` *(Implemented in `V6__academic_structure.sql`)*
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `6` (`M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id)` (`RESTRICT`) | **UQ:** `(school_id, academic_year_id, id)`, normalized case-insensitive `uq_standards_code_per_year` & `uq_standards_name_per_year`
- **Runtime grants:** `SELECT, INSERT, UPDATE` (no physical `DELETE`)

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Standard ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year scope |
| `code` | `varchar(20)` | No | — | `CHECK` normalized upper, `UQ` | `'V'`, `'VIII'`, `'NURS'` |
| `name` | `varchar(60)` | No | — | `CHECK` trimmed non-blank, `UQ` | `'V'`, `'Grade 5'`, `'Nursery'` |
| `sort_order` | `integer` | No | — | `CHECK >= 1` | Display ordering |
| `is_active` | `boolean` | No | `true` | `NOT NULL` | Soft deactivation |
| `created_at` / `updated_at` | `timestamptz` | No | `now()` | `NOT NULL` | Audit timestamps |
| `version_lock` | `bigint` | No | `0` | `@Version` | Optimistic lock |

### 13. `class_sections` *(Implemented in `V6__academic_structure.sql`)*
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `22` (`M`), `2,200` (`100M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id, standard_id)` (`RESTRICT`), optional `(school_id, class_teacher_id) -> teachers` (`RESTRICT`)
- **UQ:** `(school_id, academic_year_id, id)`, `(school_id, academic_year_id, standard_id, id)`, normalized case-insensitive `uq_cs_division_per_standard`
- **Design reconciliation (Phase 12):** Derived `display_name` (e.g. `'V G1'`) is intentionally **not** stored in PostgreSQL; API responses compute `"<standardName> <divisionLabel>"` so renaming a standard updates every child class immediately with zero dual-write drift.
- **Runtime grants:** `SELECT, INSERT, UPDATE` (no physical `DELETE`)

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Class section ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year scope |
| `standard_id` | `uuid` | No | — | `FK` | Parent standard |
| `division_label` | `varchar(20)` | No | — | `CHECK` trimmed non-blank, `UQ` w/ std | `'G1'`, `'G2'`, `'A'`, `'Blue'` |
| `sort_order` | `integer` | No | `1` | `CHECK >= 1` | Display ordering inside standard |
| `student_capacity` | `smallint` | Yes | `NULL` | `CHECK >= 1` | Optional capacity (`FR-019`) |
| `homeroom_label` | `varchar(40)` | Yes | `NULL` | `CHECK` non-blank | Optional homeroom text |
| `class_teacher_id` | `uuid` | Yes | `NULL` | `FK` (`RESTRICT`) | Optional homeroom owner (`FR-034`) |
| `is_active` | `boolean` | No | `true` | `NOT NULL` | Soft deactivation |
| `availability_revision` | `bigint` | No | `0` | `CHECK >= 0` | Powers composite availability ETag |
| `created_at` / `updated_at` | `timestamptz` | No | `now()` | `NOT NULL` | Audit timestamps |
| `version_lock` | `bigint` | No | `0` | `@Version` | Optimistic lock |

### 14. `class_slot_unavailabilities` *(Implemented in `V6__academic_structure.sql` — supersedes draft `class_unavailability`)*
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** sparse (`0–40/yr` typical)
- **PK:** `id` | **FK:** `(school_id, academic_year_id, class_section_id)` (`RESTRICT`), `(school_id, academic_year_id, time_slot_id)` (`RESTRICT`), `(school_id, academic_year_id, working_day_layout_id)` (`RESTRICT`)
- **Check:** `ck_csu_target_xor` (slot OR whole-day, never both/neither) | **Partial UQ:** `uq_csu_class_slot`, `uq_csu_class_day`
- **Runtime grants:** `SELECT, INSERT, UPDATE, DELETE` (sparse replace)

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Restriction ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year |
| `class_section_id` | `uuid` | No | — | `FK` | Target class |
| `time_slot_id` | `uuid` | Yes | `NULL` | `FK` (`XOR`) | Blocked teaching slot (`CON-H10`) |
| `working_day_layout_id` | `uuid` | Yes | `NULL` | `FK` (`XOR`) | Durable whole-day block (survives new slots) |
| `reason` | `varchar(120)` | Yes | `NULL` | — | `'Saturday sports program'` |
| `created_at` | `timestamptz` | No | `now()` | `NOT NULL` | Created timestamp |

### 15. `subjects` *(Implemented in `V7__curriculum_and_teacher_eligibility.sql`)*
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `~13–25` (`M`)
- **PK:** `id` | **UQ:** `(school_id, id)`, normalized case-insensitive `uq_subjects_code_per_school` & `uq_subjects_name_per_school`
- **Runtime grants:** `SELECT, INSERT, UPDATE` (no physical `DELETE`)

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Subject ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `code` | `varchar(24)` | No | — | `UQ (school_id, code)` | `'MATH'`, `'SCI_LAB'` |
| `name` | `varchar(100)` | No | — | `NOT NULL` | `'Mathematics'` |
| `color_hex` | `char(7)` | No | `'#3B82F6'` | `CHECK '^#[0-9A-Fa-f]{6}$'` | Grid badge color |
| `category` | `varchar(24)` | No | `'CORE'` | `CHECK` | `CORE`, `PRACTICAL`, `ELECTIVE`, `CO_CURRICULAR` |
| `is_active` | `boolean` | No | `true` | `NOT NULL` | Soft deactivation |

### 16. `subject_requirements` *(Implemented in `V7__curriculum_and_teacher_eligibility.sql` — stores `single_periods` + `double_blocks` inline, eliminating draft `lesson_block_specs` join table for V1.0!)*
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `74` standard rows + sparse overrides (`M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id, standard_id)` (`RESTRICT`), optional `MATCH SIMPLE` `(school_id, academic_year_id, standard_id, class_section_id)` (`RESTRICT`), `(school_id, subject_id)` (`RESTRICT`)
- **UQ:** partial `uq_sr_standard`, partial `uq_sr_override`
- **Check:** `ck_sr_scope_class_match`, `ck_sr_standard_positive` (`0` allowed only on `CLASS_OVERRIDE`), **`ck_sr_block_sum_exact`** (`weekly_periods = single_periods + 2 * double_blocks`)
- **Runtime grants:** `SELECT, INSERT, UPDATE, DELETE` *(DELETE strictly for removing `CLASS_OVERRIDE` rows to restore inheritance per `BR-023`)*

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Requirement ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year scope |
| `scope_type` | `varchar(16)` | No | — | `CHECK` | `'STANDARD'` or `'CLASS_OVERRIDE'` (`BR-023`) |
| `standard_id` | `uuid` | No | — | `FK` | Always populated |
| `class_section_id` | `uuid` | Yes | `NULL` | `FK` | Populated iff `CLASS_OVERRIDE` |
| `subject_id` | `uuid` | No | — | `FK` | Subject catalog item |
| `weekly_periods` | `smallint` | No | — | `CHECK >= 0` | `0` allowed for opt-out override (`EC-007`) |
| `daily_max_periods` | `smallint` | Yes | `NULL` | `CHECK > 0` | Max/day in class |
| `min_distinct_days` | `smallint` | Yes | `NULL` | `CHECK > 0` | Weekly spread floor |
| `is_active` | `boolean` | No | `true` | `NOT NULL` | Active flag |
| `version_lock` | `bigint` | No | `0` | `@Version` | Optimistic lock |

### 17. `lesson_block_specs`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `~100–180` (`M`)
- **PK:** `id` | **FK:** `(school_id, subject_requirement_id) -> subject_requirements(school_id, id) CASCADE` | **UQ:** `(school_id, subject_requirement_id, duration_periods)`
- **Check:** `duration_periods BETWEEN 1 AND 3`, `block_count > 0` *(Cross-row sum validated transactionally per `BR-005`!)*

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Block spec ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `subject_requirement_id` | `uuid` | No | — | `FK`, `UQ` | Owning requirement |
| `duration_periods` | `smallint` | No | — | `CHECK 1..3` | `1`=single, `2`=double, `3`=triple (`FR-027`) |
| `block_count` | `smallint` | No | — | `CHECK > 0` | e.g., `2` doubles + `3` singles = `7` |

### 18. `subject_slot_preferences`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `0–200` (`M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id, subject_requirement_id) CASCADE`, `(school_id, academic_year_id, time_slot_id)` | **UQ:** `(school_id, subject_requirement_id, time_slot_id)`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Pref ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year |
| `subject_requirement_id` | `uuid` | No | — | `FK`, `UQ` | Owning requirement |
| `time_slot_id` | `uuid` | No | — | `FK`, `UQ` | Target slot |
| `preference_type` | `varchar(16)` | No | — | `CHECK` | `PREFERRED`, `RESTRICTED`, `FORBIDDEN` |

---

## Domain 4: Teachers, Assignments & Rules (7 Tables)

### 19. `teachers`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `44` (`M`), `4,400` (`100M`)
- **PK:** `id` | **UQ:** `(school_id, id)`, partial `(school_id, user_id) WHERE user_id IS NOT NULL`, partial `(school_id, teacher_code) WHERE teacher_code IS NOT NULL`, partial `(school_id) WHERE is_principal_profile = true` | **Note:** `display_name` is intentionally **NOT unique** (`BR-004`).

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Immutable internal teacher ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `teacher_code` | `varchar(32)` | Yes | `NULL` | Optional `UQ` | Optional staff payroll code |
| `display_name` | `varchar(120)` | No | — | `NOT NULL` | Non-unique name (`'A. Sharma'`) |
| `employment_type` | `varchar(16)` | No | `'FULL_TIME'` | `CHECK` | `FULL_TIME`, `PART_TIME`, `VISITING` |
| `user_id` | `uuid` | Yes | `NULL` | `FK -> users(id)` | Optional login account link |
| `is_principal_profile` | `boolean` | No | `false` | Partial `UQ` | Flags principal's unified teacher record (`BR-003`) |
| `is_active` | `boolean` | No | `true` | `NOT NULL` | Soft deactivation (`BR-014`) |
| `created_at` | `timestamptz` | No | `now()` | `NOT NULL` | Created |
| `version_lock` | `bigint` | No | `0` | `@Version` | Optimistic lock |

### 20. `teacher_workload_policies`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `44/yr` (`M`)
- **PK:** `id` | **FK:** `(school_id, teacher_id) RESTRICT`, `(school_id, academic_year_id) RESTRICT` | **UQ:** `(school_id, academic_year_id, teacher_id)`
- **Check:** all caps `>= 0`; if `exact_weekly_target IS NOT NULL`, `<= max_weekly_periods`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Policy ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year-scoped policy |
| `teacher_id` | `uuid` | No | — | `FK` | Target teacher (incl. principal) |
| `teaching_enabled` | `boolean` | No | `true` | `NOT NULL` | `false` = 0 periods (`AC-003`) |
| `max_daily_periods` | `smallint` | No | — | `CHECK >= 0` | e.g., `6` (or `2` for part-time) |
| `max_weekly_periods` | `smallint` | No | — | `CHECK >= 0` | Upper bound (`33`, `OQ-001`) |
| `exact_weekly_target` | `smallint` | Yes | `NULL` | `CHECK >= 0` | Optional hard equality target |
| `preferred_weekly_target` | `smallint` | Yes | `NULL` | `CHECK >= 0` | Optional soft objective target |
| `min_free_periods_per_day` | `smallint` | Yes | `NULL` | `CHECK >= 0` | Excludes breaks (`OQ-003`) |
| `min_free_periods_per_week` | `smallint` | Yes | `NULL` | `CHECK >= 0` | Weekly free teaching floor |
| `max_consecutive_periods` | `smallint` | Yes | `NULL` | `CHECK > 0` | `CON-H12` cap |
| `version_lock` | `bigint` | No | `0` | `@Version` | Optimistic lock |

### 21. `teacher_subject_eligibilities`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `~80–150` (`M`)
- **PK:** `id` | **FK:** `(school_id, teacher_id) CASCADE`, `(school_id, subject_id) RESTRICT`, optional `MATCH SIMPLE` `(school_id, academic_year_id, standard_id)` | **Check:** `(standard_id IS NULL AND academic_year_id IS NULL) OR (standard_id IS NOT NULL AND academic_year_id IS NOT NULL)` | **UQ:** `UNIQUE NULLS NOT DISTINCT (school_id, teacher_id, subject_id, academic_year_id, standard_id)` (PostgreSQL 15+)

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Eligibility ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `teacher_id` | `uuid` | No | — | `FK` | Qualified teacher |
| `subject_id` | `uuid` | No | — | `FK` | Eligible subject |
| `academic_year_id` | `uuid` | Yes | `NULL` | `FK` | Populated iff `standard_id` set |
| `standard_id` | `uuid` | Yes | `NULL` | `FK` | `NULL` = all standards |

### 22. `teacher_slot_preferences`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `~100–500/yr` (`M`)
- **PK:** `id` | **FK:** `(school_id, teacher_id) CASCADE`, `(school_id, academic_year_id, time_slot_id)` | **UQ:** `(school_id, academic_year_id, teacher_id, time_slot_id)` *(prevents contradictory `UNAVAILABLE` + `PREFERRED`!)*

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Slot pref ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year scope |
| `teacher_id` | `uuid` | No | — | `FK`, `UQ` | Teacher |
| `time_slot_id` | `uuid` | No | — | `FK`, `UQ` | Target slot |
| `preference_type` | `varchar(24)` | No | — | `CHECK` | `UNAVAILABLE`, `PREFERRED`, `ADMIN_FREE_REQUIRED` |
| `reason` | `varchar(120)` | Yes | `NULL` | — | Optional note |

### 23. `teaching_assignments`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `~264/yr` (`M`), `~26.4k` (`100M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id, class_section_id) RESTRICT`, `(school_id, subject_id) RESTRICT`, `(school_id, teacher_id) RESTRICT`
- **UQ:** `(school_id, academic_year_id, id)`, `(school_id, academic_year_id, class_section_id, subject_id, teacher_id)` | **Check:** `allocated_weekly_periods > 0`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Assignment ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year scope |
| `class_section_id` | `uuid` | No | — | `FK` | Target class (`V-G1`) |
| `subject_id` | `uuid` | No | — | `FK` | Subject (`MATH`) |
| `teacher_id` | `uuid` | No | — | `FK` | Assigned teacher |
| `allocated_weekly_periods` | `smallint` | No | — | `CHECK > 0` | Reconciles vs effective req (`BR-006`) |
| `is_active` | `boolean` | No | `true` | `NOT NULL` | Active flag |
| `version_lock` | `bigint` | No | `0` | `@Version` | Optimistic lock |

### 24. `scheduling_rule_profiles`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `1–3/yr` (`M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id)` | **UQ:** `(school_id, id)`, partial `(school_id, academic_year_id) WHERE is_default = true`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Profile ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year scope |
| `name` | `varchar(80)` | No | — | `NOT NULL` | `'Balanced Default'` |
| `is_default` | `boolean` | No | `false` | Partial `UQ` | One default/year |
| `weights_jsonb` | `jsonb` | No | `'{}'` | `NOT NULL` | Integer soft weights (`CON-S01..S10`, `OQ-012`) |
| `policy_params_jsonb` | `jsonb` | No | `'{}'` | `NOT NULL` | Schema-validated extra tuning params |
| `profile_version` | `integer` | No | `1` | `CHECK > 0` | Bumped on weight edit |
| `version_lock` | `bigint` | No | `0` | `@Version` | Optimistic lock |

### 25. `locked_lessons`
- **Module:** `schoolconfig` | **Scope:** `school_id` | **Card:** `0–50/yr` (`M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id, teaching_assignment_id) CASCADE`, `(school_id, academic_year_id, start_time_slot_id)` | **Check:** `duration_periods BETWEEN 1 AND 3`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Lock rule ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year scope |
| `teaching_assignment_id` | `uuid` | No | — | `FK` | Pinned assignment |
| `start_time_slot_id` | `uuid` | No | — | `FK` | Starting slot (`CON-H17`) |
| `duration_periods` | `smallint` | No | `1` | `CHECK 1..3` | `1`=single, `2`=double |
| `lock_reason` | `varchar(120)` | Yes | `NULL` | — | Optional note |

---

## Domain 5: Generation Snapshots & Async Jobs (3 Tables)

### 26. `generation_snapshots`
- **Module:** `generation` | **Scope:** `school_id` | **Lifecycle:** **Immutable forever** | **Card:** `~50/yr` (`M`), `~5,000/yr` (`100M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id)`, optional `(school_id, academic_year_id, academic_term_id)`, `(school_id, rule_profile_id)` | **UQ:** `(school_id, academic_year_id, id)`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Snapshot ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year |
| `academic_term_id` | `uuid` | Yes | `NULL` | `FK` | Optional term |
| `rule_profile_id` | `uuid` | No | — | `FK` | Rule profile used |
| `source_config_revision` | `bigint` | No | — | `NOT NULL` | `schools.scheduling_config_revision` at capture |
| `snapshot_schema_version` | `smallint` | No | `1` | `CHECK > 0` | JSON contract version |
| `solver_version` | `varchar(40)` | No | — | `NOT NULL` | e.g., `'ortools-9.15.6755'` |
| `random_seed` | `bigint` | Yes | `NULL` | — | Seed *(not guaranteed cross-platform repro)* |
| `solver_settings_jsonb` | `jsonb` | No | — | `NOT NULL` | Time budget, `num_search_workers`, diversity `Δ` |
| `input_payload_jsonb` | `jsonb` | No | — | `NOT NULL` | **No emails/passwords/personal contact PII!** |
| `payload_sha256` | `varchar(64)` | No | — | `NOT NULL` | Integrity digest |
| `created_by_user_id` | `uuid` | No | — | — | Requesting principal UUID |
| `created_at` | `timestamptz` | No | `now()` | `NOT NULL` | Frozen instant |

### 27. `generation_jobs`
- **Module:** `generation` | **Scope:** `school_id` | **Card:** `~50/yr` (`M`), `~5,000/yr` (`100M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id, snapshot_id) RESTRICT` | **UQ:** `(school_id, id)`, `(school_id, idempotency_key)`, partial `uq_gen_jobs_one_active_per_school`
- **Checks:** Full `BR-022` `(status, outcome, failure_reason)` `CHECK`; `attempt_no >= 0 AND attempt_no <= max_attempts`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Job ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year |
| `snapshot_id` | `uuid` | No | — | `FK` | Immutable input snapshot |
| `requested_by_user_id` | `uuid` | No | — | — | Triggering user |
| `status` | `varchar(20)` | No | `'QUEUED'` | `CHECK` | `QUEUED`, `RUNNING`, `CANCEL_REQUESTED`, `CANCELLED`, `SUCCEEDED`, `FAILED` |
| `outcome` | `varchar(32)` | Yes | `NULL` | `CHECK` (`BR-022`) | `OPTIMAL`, `FEASIBLE`, `TIMED_OUT_*`, `INFEASIBLE`, `SOLVER_ERROR`, `EXECUTION_FAILURE`, `USER_CANCELLED` |
| `stop_reason` | `varchar(32)` | Yes | `NULL` | `CHECK` | `NATURAL_COMPLETION`, `TIME_LIMIT_REACHED`, `CANCEL_SIGNALLED`, `ERROR` |
| `failure_reason` | `varchar(40)` | Yes | `NULL` | `CHECK` (`BR-022`) | `UNSAT_PROVEN`, `MODEL_INVALID`, `INDEPENDENT_VALIDATION_FAILED`, `INFRA_ERROR`, `WORKER_INTERRUPTED`, `LEASE_EXPIRED`, `TIME_LIMIT_REACHED` |
| `idempotency_key` | `varchar(128)` | No | — | `UQ (school_id, idempotency_key)` | Client retry key |
| `request_fingerprint` | `varchar(64)` | No | — | `NOT NULL` | Detects conflicting payload reuse |
| `requested_alternatives` | `smallint` | No | `1` | `CHECK BETWEEN 1 AND 5` | Candidate target |
| `priority` | `smallint` | No | `0` | `NOT NULL` | Queue ordering |
| `attempt_no` | `smallint` | No | `0` | `CHECK` | Current attempt counter |
| `max_attempts` | `smallint` | No | `2` | `CHECK >= 1` | Bounded retry cap |
| `fencing_token` | `bigint` | No | `0` | `NOT NULL` | Strictly monotonic token incremented per claim |
| `lease_owner` | `varchar(120)` | Yes | `NULL` | — | Worker instance ID |
| `lease_expires_at` | `timestamptz` | Yes | `NULL` | — | Evaluated vs DB `NOW()` |
| `heartbeat_at` | `timestamptz` | Yes | `NULL` | — | Last worker ping |
| `cancel_requested_at` | `timestamptz` | Yes | `NULL` | — | Cancel stamp |
| `started_at` | `timestamptz` | Yes | `NULL` | — | First claim start |
| `completed_at` | `timestamptz` | Yes | `NULL` | — | Terminal instant |
| `created_at` | `timestamptz` | No | `now()` | `NOT NULL` | Enqueue time |
| `updated_at` | `timestamptz` | No | `now()` | `NOT NULL` | Last transition |

### 28. `generation_job_attempts`
- **Module:** `generation` | **Scope:** `school_id` | **Lifecycle:** **One mutable lifecycle row per attempt** *(inserted on claim; updated once on finish/expiry — never overwritten by later retries)* | **Card:** `~1–2×` jobs
- **PK:** `id` | **FK:** `(school_id, job_id) CASCADE` | **UQ:** `(school_id, job_id, attempt_no)`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Attempt ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `job_id` | `uuid` | No | — | `FK`, `UQ` | Parent job |
| `attempt_no` | `smallint` | No | — | `CHECK >= 1`, `UQ` | `1`, `2` |
| `fencing_token` | `bigint` | No | — | `NOT NULL` | Token issued for this attempt |
| `worker_id` | `varchar(120)` | No | — | `NOT NULL` | Claiming worker |
| `started_at` | `timestamptz` | No | `now()` | `NOT NULL` | Claim time |
| `ended_at` | `timestamptz` | Yes | `NULL` | — | Finish/expiry time |
| `stop_reason` | `varchar(32)` | Yes | `NULL` | — | Outcome trigger |
| `failure_reason` | `varchar(40)` | Yes | `NULL` | — | Preserves **prior** failure reasons! |
| `error_summary` | `varchar(500)` | Yes | `NULL` | — | Safe diagnostic (no secrets/stack dump) |

---

## Domain 6: Timetable Versioning, Occupancy, Validation & Publication (5 Tables)

### 29. `timetable_versions`
- **Module:** `timetable` | **Scope:** `school_id` | **Card:** `~20/yr` (`M`), `~2,000/yr` (`100M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id)`, optional `term`, `generation_job_id SET NULL`, `source_snapshot_id`, `base_version_id SET NULL` | **UQ:** `(school_id, id)`, `(school_id, academic_year_id, id)`, `(school_id, academic_year_id, version_number)`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Version ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year scope |
| `academic_term_id` | `uuid` | Yes | `NULL` | `FK` | Optional term scope |
| `generation_job_id` | `uuid` | Yes | `NULL` | `FK` (`SET NULL`) | Producing job (if generated) |
| `source_snapshot_id` | `uuid` | Yes | `NULL` | `FK` | Original immutable snapshot |
| `base_version_id` | `uuid` | Yes | `NULL` | `FK` self | Parent version if cloned/edited |
| `version_number` | `integer` | No | — | `UQ` w/ year | Human label `v1`, `v2` |
| `version_kind` | `varchar(20)` | No | — | `CHECK` | `CANDIDATE`, `DRAFT`, `PUBLISHED`, `SUPERSEDED`, `ARCHIVED` |
| `candidate_rank` | `smallint` | Yes | `NULL` | — | `1..N` inside job |
| `label` | `varchar(120)` | Yes | `NULL` | — | `'Term 1 Draft A'` |
| `source_config_revision` | `bigint` | No | — | `NOT NULL` | Snapshot config revision |
| `validated_config_revision` | `bigint` | Yes | `NULL` | — | Latest passing validation's config rev (`BR-019`) |
| `content_revision` | `bigint` | No | `1` | `CHECK >= 1` | Bumped on every manual lesson edit! |
| `quality_penalty_total` | `integer` | Yes | `NULL` | — | Weighted soft penalty (`OQ-012`) |
| `quality_breakdown_jsonb` | `jsonb` | Yes | `NULL` | — | Per-constraint penalty counts |
| `historical_labels_jsonb` | `jsonb` | Yes | `NULL` | — | Frozen school/term/legend metadata (`BR-021`) |
| `created_by_user_id` | `uuid` | Yes | `NULL` | — | Creator (null if system) |
| `created_at` | `timestamptz` | No | `now()` | `NOT NULL` | Created |
| `updated_at` | `timestamptz` | No | `now()` | `NOT NULL` | Updated |
| `version_lock` | `bigint` | No | `0` | `@Version` | Optimistic lock |

### 30. `scheduled_lessons`
- **Module:** `timetable` | **Scope:** `school_id` | **Card:** `~850–1,096/version` (`M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id, timetable_version_id) CASCADE`, `(school_id, academic_year_id, teaching_assignment_id) RESTRICT`, `(school_id, academic_year_id, class_section_id)`, `(school_id, subject_id)`, `(school_id, teacher_id)`, `(school_id, academic_year_id, start_time_slot_id)`
- **UQ:** `uq_sl_parent_identity (school_id, academic_year_id, timetable_version_id, id, class_section_id, teacher_id, duration_periods)` *(guarantees occupancy rows cannot mismatch ANY parent column!)*

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Lesson block placement ID |
| `school_id` | `uuid` | No | — | `FK`, `UQ` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK`, `UQ` | Year scope (prevents cross-year slots!) |
| `timetable_version_id` | `uuid` | No | — | `FK` (`CASCADE`), `UQ` | Owning version |
| `teaching_assignment_id` | `uuid` | No | — | `FK` (`RESTRICT`) | Source assignment |
| `class_section_id` | `uuid` | No | — | `FK`, `UQ` | Class section |
| `subject_id` | `uuid` | No | — | `FK` | Subject |
| `teacher_id` | `uuid` | No | — | `FK`, `UQ` | Teacher |
| `start_time_slot_id` | `uuid` | No | — | `FK` | Starting bell slot |
| `duration_periods` | `smallint` | No | `1` | `CHECK 1..3`, `UQ` | Single=`1`, Double=`2`, Triple=`3` |
| `is_locked` | `boolean` | No | `false` | `NOT NULL` | Locked flag on version |
| `historical_teacher_name` | `varchar(120)` | Yes | `NULL` | Frozen on publish | Preserves staff name (`BR-021`) |
| `historical_subject_name` | `varchar(100)` | Yes | `NULL` | Frozen on publish | Preserves subject label |
| `historical_class_name` | `varchar(40)` | Yes | `NULL` | Frozen on publish | Preserves class label |

### 31. `scheduled_lesson_slots` *(Multi-Period Collision Enforcer)*
- **Module:** `timetable` | **Scope:** `school_id` | **Card:** `1,096/version` (`M`), `~2.2M/yr` (`100M`)
- **PK:** `id` | **FK:** 7-col `fk_sls_parent_lesson` → `scheduled_lessons (school_id, academic_year_id, timetable_version_id, id, class_section_id, teacher_id, duration_periods) CASCADE`, `(school_id, academic_year_id, time_slot_id) RESTRICT`
- **Check:** `slot_offset >= 0 AND slot_offset < duration_periods` *(blocks offset ≥ duration & extra rows!)*
- **UQ:** `uq_sls_class_slot (school_id, timetable_version_id, time_slot_id, class_section_id)`, `uq_sls_teacher_slot (school_id, timetable_version_id, time_slot_id, teacher_id)`, `uq_sls_lesson_offset (school_id, scheduled_lesson_id, slot_offset)`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Occupancy row ID |
| `school_id` | `uuid` | No | — | `FK`, `UQ` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year scope (matches parent & slot!) |
| `timetable_version_id` | `uuid` | No | — | `FK`, `UQ` | Version scope (candidates never collide!) |
| `scheduled_lesson_id` | `uuid` | No | — | `FK` (`CASCADE`) | Parent lesson block |
| `time_slot_id` | `uuid` | No | — | `FK`, `UQ` | Exact occupied slot (`P1` AND `P2` for double!) |
| `duration_periods` | `smallint` | No | — | `FK`, `CHECK` | Must equal parent (`1..3`); caps `slot_offset` |
| `slot_offset` | `smallint` | No | `0` | `CHECK 0..dur-1`, `UQ` | `0` = first, `1` = second period |
| `class_section_id` | `uuid` | No | — | `FK`, `UQ` | Enforces `CON-H02` |
| `teacher_id` | `uuid` | No | — | `FK`, `UQ` | Enforces `CON-H01` *(future co-teaching extension)* |

### 32. `timetable_validations`
- **Module:** `timetable` | **Scope:** `school_id` | **Lifecycle:** Immutable audit record | **Card:** `1–3/version` (`M`)
- **PK:** `id` | **FK:** `(school_id, timetable_version_id) CASCADE` | **UQ:** `(school_id, timetable_version_id, id)`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Validation record ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `timetable_version_id` | `uuid` | No | — | `FK` | Checked version |
| `validated_content_revision` | `bigint` | No | — | `NOT NULL` | Exact `content_revision` checked! |
| `validated_config_revision` | `bigint` | No | — | `NOT NULL` | Exact `scheduling_config_revision` checked! |
| `validator_version` | `varchar(40)` | No | — | `NOT NULL` | Independent validator version |
| `validation_trigger` | `varchar(28)` | No | — | `CHECK` | `GENERATION`, `MANUAL_EDIT`, `EXPLICIT_REVALIDATION`, `PRE_PUBLISH` |
| `is_valid` | `boolean` | No | — | `NOT NULL` | `true` iff `hard_violation_count = 0` |
| `hard_violation_count` | `integer` | No | — | `CHECK >= 0` | Must be `0` to publish (`BR-010`) |
| `violations_jsonb` | `jsonb` | No | `'[]'` | `NOT NULL` | Structured rule violation list |
| `validated_by_user_id` | `uuid` | Yes | `NULL` | — | Principal if manual trigger |
| `validated_at` | `timestamptz` | No | `now()` | `NOT NULL` | Check timestamp |

### 33. `timetable_publications`
- **Module:** `timetable` | **Scope:** `school_id` | **Card:** `1–10/yr` (`M`)
- **PK:** `id` | **FK:** `(school_id, academic_year_id, timetable_version_id) RESTRICT`, `(school_id, timetable_version_id, validation_record_id) RESTRICT`, optional term | **GiST:** `ex_pub_no_overlap` on `(school_id, academic_year_id, timetable_scope, effective_range)` where `publication_status IN ('ACTIVE','SCHEDULED')`

| Column | Type | Null | Default | Key / Constraint | Purpose / Example |
| --- | --- | --- | --- | --- | --- |
| `id` | `uuid` | No | app UUIDv7 | `PK` | Publication event ID |
| `school_id` | `uuid` | No | — | `FK` | Tenant |
| `academic_year_id` | `uuid` | No | — | `FK` | Year scope |
| `academic_term_id` | `uuid` | Yes | `NULL` | `FK` | Optional term scope |
| `timetable_scope` | `varchar(40)` | No | `'WHOLE_SCHOOL'` | `CHECK = 'WHOLE_SCHOOL'` (V1.0) | Prevents ambiguous partial/term overlap in V1.0 |
| `timetable_version_id` | `uuid` | No | — | `FK` (`RESTRICT`) | Published version (**protects from delete!**) |
| `validation_record_id` | `uuid` | No | — | `FK` (`RESTRICT`) | Passing validation proof |
| `effective_range` | `daterange` | No | — | `CHECK NOT isempty(...)` + **GiST** | `[2026-06-15,)` or `[2026-06-15, 2026-10-31)` |
| `publication_status` | `varchar(16)` | No | `'ACTIVE'` | `CHECK` | `ACTIVE`, `SCHEDULED`, `SUPERSEDED`, `CANCELLED` |
| `published_by_user_id` | `uuid` | No | — | — | Authorizing principal |
| `published_at` | `timestamptz` | No | `now()` | `NOT NULL` | Publish instant |
| `replaced_by_publication_id` | `uuid` | Yes | `NULL` | `FK` self | Lineage pointer |
| `notes` | `text` | Yes | `NULL` | — | Optional publish/rollback note |
| `version_lock` | `bigint` | No | `0` | `@Version` | Optimistic lock |

*(Implementation note on `scheduled_lesson_slots.room_id`: omit this column in V1.0 SQL and add it via a clean `ALTER TABLE` migration when V1.2 Rooms launches — keeping V1.0 lean with zero dead columns!)*

---

## Implemented Phase F6 Addendum (`V12__timetable_drafts_revisions_and_publications.sql`)

To deliver manual editing, persistent undo/redo, and immutable publication without duplicating full snapshots on every edit, `V12` implements two dedicated tables in module `timetable`:

- **`timetable_versions`** (`PK id`, `UQ (school_id, id)`, `UQ (school_id, academic_year_id, version_number)`, `FK (school_id, academic_year_id) -> academic_years ON DELETE RESTRICT`): Stores one `input_snapshot_json`, one `display_metadata_json`, and one `current_placements_json` per draft/published/superseded version for `O(1)` active-state reads, along with `canonical_hash`, `quality_score`, `quality_breakdown_json`, `validation_valid = true` (`ck_tv_valid`), `hard_violation_count = 0` (`ck_tv_zero_violations`), `current_revision_no`/`max_revision_no`/`manual_edit_count`, and `@Version` `version_lock`. Partial unique index **`uq_tv_one_current_published`** enforces at most one `PUBLISHED` timetable per `(school_id, academic_year_id)`. Trigger **`trg_tv_immutable_published`** prevents deleting or mutating content/snapshot columns of `PUBLISHED`/`SUPERSEDED` rows and blocks invalid status reversals.
- **`timetable_revisions`** (`PK id`, `UQ (timetable_version_id, revision_no)`, partial `UQ uq_tr_version_idem`, `FK (school_id, timetable_version_id) -> timetable_versions ON DELETE RESTRICT`): Append-oriented compact edit log holding only 1–2 lesson deltas (`before_lessons_json`, `after_lessons_json`), `action_type` (`INITIAL`, `MOVE`, `SWAP`, `DUPLICATE`, `RESTORE`, `PUBLISH`), `is_active_branch`, `canonical_hash`, `quality_score`, `quality_delta`, and actor metadata. New edits after undo mark superseded redo revisions `is_active_branch = false` without deleting audit history. Runtime role has `SELECT, INSERT, UPDATE` only (no `DELETE` grant on either table).
