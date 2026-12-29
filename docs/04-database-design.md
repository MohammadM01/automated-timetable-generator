# Relational Database Architecture — iSM Timetables

**Document Status:** `PROPOSED` (Phase 3 Design Only — No Executable SQL or Migrations Created Yet)  
**Database Engine:** PostgreSQL (`17.x` or `18.x` line; exact version locked at scaffolding)  
**Persistence / Migrations:** Spring Data JPA / Hibernate (`ddl-auto=validate`) + Flyway  
**Tenancy Model:** Shared Database, Shared Schema, `school_id` Scoping + Composite Tenant FKs (RLS evaluated in [tenant-isolation.md](database/tenant-isolation.md))

---

## 1. Design Objectives & Guardrails

1. **Tenant isolation by schema:** Every tenant-owned foreign key includes `school_id` (`(school_id, ref_id)`) so cross-school links are physically impossible even if application code has a bug.
2. **Scheduling correctness in PostgreSQL:** Explicit per-slot occupancy (`scheduled_lesson_slots`) prevents **both** single- and multi-period collisions per timetable version; GiST exclusion constraints prevent overlapping published date ranges.
3. **Immutable history & snapshots:** Frozen `generation_snapshots`, versioned `timetable_versions`, frozen published labels, and append-only `audit_events` keep historical reports honest.
4. **Durable async job queue without extra infra:** `generation_jobs` + `generation_job_attempts` + `FOR UPDATE SKIP LOCKED` + partial unique index + SQL `CHECK` constraints enforcing `BR-022`.
5. **Pragmatic relational discipline (what we avoid):** No EAV tables, no storing the whole domain in JSONB, no database-per-module infrastructure, no premature partitioning or sharding, and no redundant tables without clear ownership.

---

## 2. Primary Key Strategy (`ADR-0007`)

- **Proposed Standard:** **Application-generated `UUID` using time-ordered `UUIDv7`** (`128-bit`, stored as native PostgreSQL `uuid` — `16 bytes`).
- **Why UUIDv7 (Official Docs Verified — Java 21 / Hibernate 7):**
  - Java 21's standard `java.util.UUID` provides v3 and v4 only — **no built-in UUIDv7 generator**.
  - **Hibernate 7** (bundled with Spring Boot 4.x) natively supports **`@UuidGenerator(style = UuidGenerator.Style.VERSION_7)`** (RFC 9562), removing any need for an extra UUID library on JPA entities. *(Non-JPA code or Hibernate < 6.5 would require a small vetted generator library — confirm exact version during scaffolding.)*
  - Avoids predictable sequential ID enumeration on URLs (`BIGINT`) AND improves B-tree write locality vs. random `UUIDv4` (note: **does not eliminate all fragmentation** under updates/deletes/secondary indexes/multi-node bursts, and leaks approximate creation `ms` timestamp).
  - Never treated as authorization evidence (`BR-002`).
- **Timestamp & Numeric Standards:**
  - Instants: `timestamptz` (UTC internally, formatted to `schools.timezone` in UI/exports).
  - Calendar dates: `date` (for academic year ranges & publication `daterange`).
  - Bell times: `time` (local wall-clock time within the school's timezone).
  - Bounded categorical values: `varchar` + explicit `CHECK (col IN (...))` (avoids painful PostgreSQL `ALTER TYPE ... DROP VALUE` DDL during evolution).
  - Mutable editable aggregates carry `version_lock bigint NOT NULL DEFAULT 0` (`@Version`).

---

## 3. Initial-Release Table Inventory (`33` Core Tables + `2` Framework-Managed)

| # | Table Name | Owning Module | Purpose | Primary Key | Tenant Scope |
| ---: | --- | --- | --- | --- | --- |
| 1 | `users` | `identity` | Global user credentials & account lifecycle | `id uuid` | Global (no `school_id`) |
| 2 | `schools` | `schoolconfig` | Tenant root, profile, timezone, `scheduling_config_revision` | `id uuid` | Tenant Root (`id`) |
| 3 | `school_memberships` | `identity` | Links users to schools w/ role & optional `teacher_id` | `id uuid` | `school_id` |
| 4 | `password_reset_tokens` | `identity` | Single-use hashed expiring recovery tokens (`OQ-017`) | `id uuid` | Global (user ref) |
| 5 | `school_settings` | `schoolconfig` | Scheduling policy flags (`unused_slot_policy`, `break_resets_consecutive`, concurrency caps) | `school_id uuid` | `school_id` (1:1 w/ `schools`) |
| 6 | `school_assets` | `schoolconfig` | Uploaded school logo metadata (MIME, size, SHA-256, storage key) | `id uuid` | `school_id` |
| 7 | `audit_events` | `audit` | Append-only security, config, job, revalidation & publication trail | `id uuid` | `school_id` *(nullable for pre-tenant auth)* |
| 8 | `academic_years` | `schoolconfig` | School annual instructional cycle (`2026-2027`) | `id uuid` | `school_id` |
| 9 | `academic_terms` | `schoolconfig` | Optional term/semester subdivisions inside an academic year | `id uuid` | `school_id` |
| 10 | `working_day_layouts` | `schoolconfig` | Per-weekday working flag & instructional period count | `id uuid` | `school_id` |
| 11 | `time_slots` | `schoolconfig` | Ordered daily bell slots (`TEACHING`, `BREAK`, `ASSEMBLY`, `BLOCKED`) + `break_group_no` | `id uuid` | `school_id` |
| 12 | `standards` | `schoolconfig` | Dynamic grade/year levels per academic year (e.g., `Standard V`) | `id uuid` | `school_id` |
| 13 | `class_sections` | `schoolconfig` | Concrete scheduling classes (e.g., `V-G1` w/ `division_label` attribute) | `id uuid` | `school_id` |
| 14 | `class_unavailability` | `schoolconfig` | Class-specific blocked/unavailable slots (`CON-H10`) | `id uuid` | `school_id` |
| 15 | `subjects` | `schoolconfig` | School-scoped subject catalog (`UNIQUE (school_id, code)`) | `id uuid` | `school_id` |
| 16 | `subject_requirements` | `schoolconfig` | Standard default **or** complete class-override weekly requirement (`BR-023`) | `id uuid` | `school_id` |
| 17 | `lesson_block_specs` | `schoolconfig` | Explicit `(duration_periods, block_count)` breakdown (`BR-005`) | `id uuid` | `school_id` |
| 18 | `subject_slot_preferences` | `schoolconfig` | Preferred / restricted / forbidden slots per requirement (`FR-028`) | `id uuid` | `school_id` |
| 19 | `teachers` | `schoolconfig` | Permanent staff identity (immutable UUID, non-unique name, optional `user_id`) | `id uuid` | `school_id` |
| 20 | `teacher_workload_policies` | `schoolconfig` | Academic-year workload caps, optional exact/preferred targets, min free, max consecutive | `id uuid` | `school_id` |
| 21 | `teacher_subject_eligibilities` | `schoolconfig` | Qualified `(teacher, subject, optional standard)` matrix | `id uuid` | `school_id` |
| 22 | `teacher_slot_preferences` | `schoolconfig` | Unified `UNAVAILABLE` / `PREFERRED` / `ADMIN_FREE_REQUIRED` per slot | `id uuid` | `school_id` |
| 23 | `teaching_assignments` | `schoolconfig` | `(teacher, subject, class_section, allocated_weekly_periods)` | `id uuid` | `school_id` |
| 24 | `scheduling_rule_profiles` | `schoolconfig` | Soft-constraint weights & typed policy JSONB per academic year | `id uuid` | `school_id` |
| 25 | `locked_lessons` | `schoolconfig` | Pinned `(assignment, start_slot, duration)` rules (`CON-H17`) | `id uuid` | `school_id` |
| 26 | `generation_snapshots` | `generation` | Immutable frozen scheduling input JSONB + SHA-256 + schema/solver versions | `id uuid` | `school_id` |
| 27 | `generation_jobs` | `generation` | Persistent async job queue, `BR-022` states, lease, fencing, idempotency | `id uuid` | `school_id` |
| 28 | `generation_job_attempts` | `generation` | Mutable one-row-per-attempt retry/diagnostic history | `id uuid` | `school_id` |
| 29 | `timetable_versions` | `timetable` | Candidates, drafts, published/superseded/archived versions + frozen labels | `id uuid` | `school_id` |
| 30 | `scheduled_lessons` | `timetable` | Logical lesson block placement (`start_time_slot_id`, `duration_periods`) | `id uuid` | `school_id` |
| 31 | `scheduled_lesson_slots` | `timetable` | **Per-slot occupancy** enforcing zero teacher/class/room collisions | `id uuid` | `school_id` |
| 32 | `timetable_validations` | `timetable` | Auditable validation record binding `content_revision` + `config_revision` | `id uuid` | `school_id` |
| 33 | `timetable_publications` | `timetable` | Atomic publish pointer + `daterange` history w/ GiST non-overlap constraint | `id uuid` | `school_id` |

### Framework-Managed Tables (Not Hand-Rolled)
- **`spring_session`** & **`spring_session_attributes`** — Managed by Spring Session JDBC under the `OQ-015` server-side cookie session baseline.

---

## 4. Candidate Entity Evaluation (Why Some Concepts Are NOT Separate Tables in V1.0)

| Candidate Concept | Decision | Rationale |
| --- | --- | --- |
| Separate `divisions` lookup table | **Attribute `division_label` on `class_sections`** | Division labels (`G1`, `G2`, `A`, `B`) carry zero independent lifecycle or attributes; avoiding a join simplifies queries and overrides cleanly. |
| Separate `roles` lookup table | **`CHECK` constraint on `school_memberships.role`** | V1.0 has only `PRINCIPAL`; extensible via check constraint update (no redundant join table). |
| Separate `teacher_availability` + `unavailability` + `preferred_slots` | **Unified `teacher_slot_preferences`** | Prevents contradictory state (a teacher marked both `UNAVAILABLE` and `PREFERRED` on the same slot) via a single `UNIQUE` key. |
| Separate `standard_subject_requirements` + `class_subject_overrides` | **Unified `subject_requirements` (`scope_type`)** | Gives `lesson_block_specs` and `subject_slot_preferences` ONE clean non-null FK instead of awkward dual nullable XOR foreign keys. |
| Separate `candidate_scores` table | **Columns on `timetable_versions`** | Strictly 1:1 with a timetable version (`quality_penalty_total`, `quality_breakdown_jsonb`). |
| Separate `teacher_day_limits` table | **Deferred (V1.1)** | Rarely needed in V1.0; easily added without altering `teacher_workload_policies`. |
| Separate `school_config_revisions` log table | **Counter on `schools` + `audit_events`** | Monotonic `scheduling_config_revision bigint` on `schools` enables fast atomic locking; change details live in `audit_events`. |

---

## 5. Deferred Future Tables (Out of V1.0 Scope — Do Not Create Yet)

| Future Domain | Planned Tables | Target Release |
| --- | --- | --- |
| **Rooms & Labs** | `rooms`, `room_types`, `subject_room_requirements` *(note `scheduled_lesson_slots.room_id` nullable stub or add in V1.2 migration!)* | V1.2 |
| **Co-Teaching / Split Groups** | `teaching_assignment_teachers`, `student_groups`, `scheduled_lesson_slot_teachers` | V1.2 |
| **Substitutions** | `teacher_absences`, `substitution_assignments`, `daily_timetable_exceptions` | V1.2 |
| **Academic Calendar v2** | `holidays`, `special_working_days`, `school_shifts`, `schedule_cycles`, `buildings`, `travel_times` | V1.1–V3.0 |
| **Commercial SaaS Billing** | `subscription_plans`, `school_subscriptions`, `plan_entitlements`, `payment_events`, `webhook_idempotency_keys` | V2.0 |
| **Extended Ops** | `exam_timetables`, `room_bookings`, `attendance_records`, `share_links` | V3.0 |

---

## 6. Hybrid Rule Persistence Decision (Section 6.6)

Evaluated options for storing scheduling rules and soft-constraint weights:
1. **All relational columns:** Best type safety, verbose migrations every time a soft weight is added.
2. **All JSONB:** Flexible, loses DB validation on core hard caps (`max_daily_periods`, `min_free_periods`).
3. **Unrestricted Rules Engine (DSL/EAV):** Severe over-engineering and debugging nightmare.
4. **Selected — Hybrid Approach:**
   - **Hard structural & workload limits** live in **strongly typed relational columns** (`teacher_workload_policies`, `subject_requirements`, `lesson_block_specs`, `time_slots`, `locked_lessons`, `school_settings`) with real PostgreSQL `CHECK` and FK constraints.
   - **Soft optimization weights & extensible tunable parameters** (`CON-S01`–`CON-S10`) live in **schema-validated `weights_jsonb` / `policy_params_jsonb`** inside `scheduling_rule_profiles` (validated strictly by Bean Validation / Java DTO schemas before save and stamped inside immutable `generation_snapshots`).

---

## 7. Incremental Forward-Only Schema Additions (Post-Baseline)

- **`V13__excel_import_batches.sql` (`import_batches`):** Tracks tenant-scoped Excel import previews, validated JSONB payloads, column mappings, conflict mode, optimistic `base_config_revision`, idempotency key (`uq_ib_school_idem`), expiration (`expires_at`), and commit summary results. Composite tenant FK `(school_id, academic_year_id)` references `academic_years`; runtime role receives `SELECT, INSERT, UPDATE` grants only (no `DELETE`).
- **`V14__teacher_substitution_management.sql` (`substitution_policies`, `teacher_absences`, `substitution_plans`, `substitution_assignments`):** Date-specific substitution overlays bound to immutable published `timetable_versions`, strict composite tenant FKs, conflict-prevention partial unique indexes (`uq_sa_sub_slot_active`, `uq_sa_class_slot_active`), idempotent confirmation (`uq_spl_school_idem`), optimistic `version_lock`, and private absence notes strictly isolated from distributed reports. Runtime role receives `SELECT, INSERT, UPDATE` only (no `DELETE`).

---

## 8. Navigation to Phase 3 Database Specifications

- [Data Dictionary (all 33 tables & columns)](database/data-dictionary.md)
- [Relationships & Delete Actions](database/relationships.md)
- [Normalization Walkthrough (UNF → BCNF)](database/normalization.md)
- [Constraints, Collision Prevention & Integrity](database/constraints-and-integrity.md)
- [Indexing Strategy & Query Catalog](database/indexing-strategy.md)
- [Transactions & Concurrency Control](database/transactions-and-concurrency.md)
- [Multi-Tenant Isolation & RLS Evaluation](database/tenant-isolation.md)
- [Data Lifecycle & Retention](database/lifecycle-and-retention.md)
- [Flyway Migration Strategy](database/migration-strategy.md)
- [Database Integrity Test Plan (`DB-IT-001`–`DB-IT-030`)](database/integrity-test-plan.md)
- **ER Diagrams:** [Overview](diagrams/database-erd-overview.md) | [Identity & Tenancy](diagrams/identity-and-tenancy-erd.md) | [School Config](diagrams/school-configuration-erd.md) | [Assignments](diagrams/teaching-assignment-erd.md) | [Scheduling & Jobs](diagrams/scheduling-and-jobs-erd.md) | [Timetable Versioning](diagrams/timetable-versioning-erd.md)
- **Database ADRs:** [ADR-0007](adr/0007-database-identifier-strategy.md) | [ADR-0008](adr/0008-relational-integrity-and-tenant-isolation.md) | [ADR-0009](adr/0009-timetable-versioning.md) | [ADR-0010](adr/0010-job-concurrency-and-persistence.md)

## Forward-Only Migrations (Post-V13)

- **Phase F12 (`V14__teacher_substitution_management.sql`):** Adds `substitution_policies`, `teacher_absences`, `substitution_plans`, and `substitution_assignments` with composite tenant FKs, active conflict partial unique indexes, idempotent confirm keys, and `SELECT/INSERT/UPDATE` runtime grants (no `DELETE`).
- **Phase F13 (`V15__room_and_resource_management.sql`):** Adds optional `room_settings` (`room_scheduling_enabled DEFAULT false`), `rooms` (soft-deactivated, no runtime `DELETE`), `room_availability_overrides`, `class_room_policies`, `subject_room_requirements`, and `locked_lesson_rooms` with composite tenant FKs and capacity/category check constraints.
