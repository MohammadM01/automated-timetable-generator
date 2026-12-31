# ADR-0019: School Data Reset and Controlled Deletion Architecture

**Status:** `APPROVED` (Phase F15.3)  
**Date:** 2026-12-31  

## Context

iSM Timetables is a multi-tenant school scheduling SaaS where runtime database access runs under a restricted DML-only PostgreSQL role (`ism_runtime`) without `DELETE` rights on immutable/historical tables (`timetable_versions`, `timetable_revisions`, `generation_job_alternatives`, `audit_events`, `users`, `schools`, `school_memberships`). Additionally, `trg_tv_immutable_published` blocks deleting `PUBLISHED` and `SUPERSEDED` timetable versions.

Schools need safe permanent record deletion, timetable resets, single academic-year resets, complete school operational data resets (preserving owner login), and permanent single-owner account deletion — without weakening tenant isolation or granting blanket `DELETE`/`TRUNCATE` privileges.

## Decision

1. **Preserve least privilege via `SECURITY DEFINER` purge functions** (in `V16__data_management_and_controlled_deletion.sql`), each pinned with `SET search_path = "${appSchema}", pg_catalog` and `EXECUTE` granted exclusively to `ism_runtime`:
   - `fn_delete_timetable_draft(school_id, version_id)` — removes only `DRAFT` versions and their revisions.
   - `fn_delete_generation_job(school_id, job_id)` — removes only non-active jobs (`QUEUED`/`RUNNING` rejected with `55P03`).
   - `fn_delete_substitution_plan(school_id, plan_id)` — removes a plan and its assignments atomically.
   - `fn_purge_school_timetables(school_id, year_id, include_published)` — clears drafts, jobs, and alternatives; deletes published/superseded versions and bound substitutions **only** when `include_published = true`.
   - `fn_purge_academic_year_data(school_id, year_id, remove_year)` — removes all child data for one academic year while preserving shared school-level teachers, subjects, and rooms.
   - `fn_purge_school_operational_data(school_id)` — physically deletes all operational data across all 33 operational/year/historical tables, resets `school_settings` to fresh-registration defaults, and increments both `scheduling_config_revision` and `data_reset_epoch`.
   - `fn_delete_owner_account_and_school(school_id, actor_user_id)` — blocks multi-school users or multi-member schools, runs the full school purge, removes memberships/settings/sessions, marks the school tombstone `CLOSED` (`'Deleted school'`), and anonymizes the user row (`deleted-<uuid>@deleted.invalid`, `password_hash='!DELETED!'`) so append-only `audit_events` FK integrity remains intact and the original email can re-register later.
2. **Transaction-local immutability override:** `fn_protect_immutable_timetable_version()` continues rejecting normal `DELETE`s of `PUBLISHED`/`SUPERSEDED` rows and only permits deletion when `current_setting('ism.allow_controlled_timetable_delete', true) = 'on'`, set and immediately cleared via `set_config(..., true)` strictly inside the `SECURITY DEFINER` purge functions.
3. **Row-level serialization & active-job fencing:** Every purge acquires `SELECT ... FROM schools WHERE id = p_school_id FOR UPDATE`, rejects active `QUEUED`/`RUNNING` generation jobs (`409 Conflict`), and advances `schools.data_reset_epoch` + `scheduling_config_revision`.
4. **Two-stage server-bound confirmation:** `data_management_confirmations` stores short-lived (10-minute), single-use preview tokens bound to `(school_id, actor_user_id, action_type, target_academic_year_id, include_published, remove_academic_year, expected_config_revision, expected_reset_epoch, idempotency_key)`. Confirmation requires Argon2id current-password reauthentication, exact typed confirmation (`RESET` or exact school name; `DELETE` or exact email for account deletion), and explicit acknowledgement.
5. **Append-only minimal audit:** `audit_events` remains strictly `SELECT, INSERT` for `ism_runtime`; reset/deletion records store only actor ID, school ID, action type, timestamp, outcome, correlation ID, and numeric row counts — never deleted content or credentials.

## Consequences

- Zero `TRUNCATE`, zero `DROP`, zero disabled FKs, zero blanket runtime `DELETE` on historical/audit/identity tables.
- Works identically on local PostgreSQL 17 and Neon PostgreSQL regardless of runtime `search_path`.
- Account deletion preserves only a minimal anonymized `CLOSED` school tombstone required by `fk_audit_school` (documented honestly; does not claim erasure from historical infrastructure backups).
