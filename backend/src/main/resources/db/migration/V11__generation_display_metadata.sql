-- =============================================================================
-- iSM Timetables — V11 Immutable Historical Generation Display Metadata
-- =============================================================================
-- Scope: Phase F5 — Stores a safe, immutable display-only metadata projection
--   alongside each generation job so historical timetables remain accurately
--   readable (days, breaks, variable periods, class/teacher/subject labels,
--   availability states) even after mutable school configuration changes.
--
-- Notes:
--   - Nullable so existing V10 rows stay valid without destructive backfill.
--   - Runtime role already holds SELECT/INSERT/UPDATE on generation_jobs.
--   - Never stores raw solver internals, passwords, emails, or account data.
-- =============================================================================

ALTER TABLE "${appSchema}".generation_jobs
  ADD COLUMN display_metadata_json jsonb NULL;

