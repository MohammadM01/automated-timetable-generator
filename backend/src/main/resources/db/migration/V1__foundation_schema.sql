-- =============================================================================
-- iSM Timetables — V1 Foundation Schema & Least-Privilege Runtime Grants
-- =============================================================================
-- Scope: Foundation only.
--   - Ensures dedicated application schema exists and is locked down.
--   - Grants least-privilege schema USAGE + future DML defaults to runtime role.
--   - Does NOT create business tables, dummy tables, or test tables.
--   - Business tables start cleanly at V2+ in later authorized phases.
--
-- Extension note:
--   btree_gist is provisioned during database bootstrap (initdb under admin)
--   so the Flyway migration role remains NOSUPERUSER / least-privilege.
-- =============================================================================

CREATE SCHEMA IF NOT EXISTS "${appSchema}";

REVOKE ALL ON SCHEMA "${appSchema}" FROM PUBLIC;

GRANT USAGE ON SCHEMA "${appSchema}" TO "${appRuntimeRole}";

-- Future tables and sequences created by the migration owner automatically grant
-- DML-only privileges (no DDL, no TRUNCATE, no REFERENCES mutation) to runtime role.
ALTER DEFAULT PRIVILEGES IN SCHEMA "${appSchema}"
  GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO "${appRuntimeRole}";

ALTER DEFAULT PRIVILEGES IN SCHEMA "${appSchema}"
  GRANT USAGE, SELECT ON SEQUENCES TO "${appRuntimeRole}";
