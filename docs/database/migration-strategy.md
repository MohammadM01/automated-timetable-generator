# Flyway Migration Strategy — iSM Timetables

**Document Status:** `PROPOSED` (Phase 3 Design — Zero Executable SQL Migrations Created Yet)

---

## 1. Conventions & Governance

- **Tool:** Flyway (managed by Spring Boot BOM) with `spring.jpa.hibernate.ddl-auto=validate` outside throwaway unit experiments.
- **Versioned Naming:** `V<major_seq>__<snake_case_description>.sql` (e.g., `V1__enable_extensions_and_identity.sql`).
- **Immutability Rule:** Once a migration has been applied to any shared environment, **NEVER edit or delete it**. Fix issues strictly with a new forward migration (`V<N+1>__...sql`).
- **Repeatable Migrations (`R__*.sql`):** Reserved strictly for idempotent views/functions (if ever introduced later — e.g., future RLS helper functions). Never put table DDL inside repeatable scripts.

---

## 2. Proposed Dependency-Ordered Migration Plan (Future Phase)

1. `V1__extensions_and_core_identity.sql` — `btree_gist`, `users`, `schools`, `school_settings`, `school_assets`, `school_memberships`, `password_reset_tokens`, `audit_events` (+ Spring Session JDBC schema if separate or vendor-supplied script).
2. `V2__academic_calendar.sql` — `academic_years`, `academic_terms`, `working_day_layouts`, `time_slots` (w/ non-overlap GiST exclusion).
3. `V3__academic_structure.sql` — `standards`, `class_sections`, `class_unavailability`, `subjects`, `subject_requirements`, `lesson_block_specs`, `subject_slot_preferences`.
4. `V4__teachers_and_assignments.sql` — `teachers`, `teacher_workload_policies`, `teacher_subject_eligibilities`, `teacher_slot_preferences`, `teaching_assignments`, `scheduling_rule_profiles`, `locked_lessons`.
5. `V5__generation_and_jobs.sql` — `generation_snapshots`, `generation_jobs` (w/ `BR-022` `CHECK` & partial unique indexes), `generation_job_attempts`.
6. `V6__timetable_versioning_and_publication.sql` — `timetable_versions`, `scheduled_lessons`, `scheduled_lesson_slots`, `timetable_validations`, `timetable_publications` (w/ `daterange` GiST exclusion).
7. *(Optional later)* `V7__enable_row_level_security.sql` — Enabled **only** after `OQ-016` pooling/worker/negative-test design is approved.

---

## 3. Environment Execution & Verification Strategy

| Environment | Strategy |
| --- | --- |
| **Local Dev** | Fresh PostgreSQL container via Docker Compose; Flyway runs automatically on Spring Boot startup against empty schema. |
| **Automated Tests** | **Testcontainers PostgreSQL** executes the **exact same** Flyway migrations from scratch on every integration suite, verifying `ddl-auto=validate`, constraints, partial uniques, and GiST exclusions. |
| **CI** | Clean migrate + Testcontainers integration tests + migration filename/order check. |
| **Production (Future)** | Run migrations via dedicated **owner/migration DB role** (distinct from runtime `NOBYPASSRLS` app role), gated by verified pre-deploy backup snapshot. |

---

## 4. Expand-and-Contract (Zero-Downtime Schema Evolution)

For breaking changes once schools are live, never rename/drop an in-use column in one deploy:
1. **Expand:** Add new nullable column / new table; dual-write in application.
2. **Backfill:** Populate existing rows in bounded, batched updates (never one giant table-locking `UPDATE`).
3. **Switch Reads:** Deploy app reading from new column/table.
4. **Contract:** In a later release after verification, make new column `NOT NULL` and drop old column.

### Destructive Change Restrictions
- Never `DROP TABLE`, `DROP COLUMN`, `TRUNCATE`, or rewrite released migrations without explicit architect/owner approval and tested backup.
- Add large indexes in production using `CREATE INDEX CONCURRENTLY` (configured outside Flyway transaction blocks when needed).

---

## 5. Backups & Recovery
- Take a logical backup (`pg_dump`) / managed point-in-time snapshot before production schema migrations.
- Maintain a tested restore procedure into a disposable PostgreSQL instance (Target: `NFR-016` RPO `<= 24 h`, RTO `<= 4 h`).
- Remember: **rollback of a failed destructive migration is backup-restore**, not "undoing SQL" — validate migrations thoroughly in Testcontainers + staging first!

---

## Related Documentation
- [Database Design Overview](../04-database-design.md)
- [Tenant Isolation & RLS](tenant-isolation.md)
