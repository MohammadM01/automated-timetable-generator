#!/usr/bin/env bash
# =============================================================================
# iSM Timetables — Fresh Database Role & Extension Bootstrap
# =============================================================================
# Runs ONCE when Docker initializes a brand-new PostgreSQL data volume.
# It does NOT re-run automatically when an existing volume is reused.
# Zero secret values are embedded here; all credentials come from env vars.
# =============================================================================

set -euo pipefail

: "${POSTGRES_DB:?POSTGRES_DB is required}"
: "${POSTGRES_USER:?POSTGRES_USER is required}"
: "${DB_SCHEMA:?DB_SCHEMA is required}"
: "${DB_MIGRATOR_USER:?DB_MIGRATOR_USER is required}"
: "${DB_MIGRATOR_PASSWORD:?DB_MIGRATOR_PASSWORD is required}"
: "${DB_APP_USER:?DB_APP_USER is required}"
: "${DB_APP_PASSWORD:?DB_APP_PASSWORD is required}"

# Basic identifier validation (letters, digits, underscore; starts with letter/underscore)
for ident in "$DB_SCHEMA" "$DB_MIGRATOR_USER" "$DB_APP_USER"; do
    if [[ ! "$ident" =~ ^[a-z_][a-z0-9_]{0,62}$ ]]; then
        echo "Invalid PostgreSQL identifier supplied: '$ident'" >&2
        exit 1
    fi
done

if [[ "$DB_MIGRATOR_USER" == "$DB_APP_USER" ]]; then
    echo "DB_MIGRATOR_USER and DB_APP_USER must be distinct roles." >&2
    exit 1
fi

psql -v ON_ERROR_STOP=1 \
     -U "$POSTGRES_USER" \
     -d "$POSTGRES_DB" \
     -v db_name="$POSTGRES_DB" \
     -v db_schema="$DB_SCHEMA" \
     -v migrator_user="$DB_MIGRATOR_USER" \
     -v migrator_password="$DB_MIGRATOR_PASSWORD" \
     -v app_user="$DB_APP_USER" \
     -v app_password="$DB_APP_PASSWORD" <<-'EOSQL'
    -- 1. Required PostgreSQL extension for future GiST exclusion constraints
    CREATE EXTENSION IF NOT EXISTS btree_gist;

    -- 2. Lock down default public schema creation
    REVOKE CREATE ON SCHEMA public FROM PUBLIC;

    -- 3. Create migration / schema owner role (non-superuser, owns app schema)
    CREATE ROLE :"migrator_user"
        WITH LOGIN
        NOSUPERUSER
        NOCREATEDB
        NOCREATEROLE
        NOREPLICATION
        NOBYPASSRLS
        PASSWORD :'migrator_password';

    -- 4. Create restricted runtime application role (non-superuser, DML only)
    CREATE ROLE :"app_user"
        WITH LOGIN
        NOSUPERUSER
        NOCREATEDB
        NOCREATEROLE
        NOREPLICATION
        NOBYPASSRLS
        PASSWORD :'app_password';

    -- 5. Database-level privileges
    REVOKE ALL ON DATABASE :"db_name" FROM PUBLIC;
    GRANT CONNECT, TEMPORARY ON DATABASE :"db_name" TO :"migrator_user";
    GRANT CREATE ON DATABASE :"db_name" TO :"migrator_user";
    GRANT CONNECT ON DATABASE :"db_name" TO :"app_user";

    -- 6. Pre-create dedicated application schema owned by migrator (not admin, not app role)
    CREATE SCHEMA IF NOT EXISTS :"db_schema" AUTHORIZATION :"migrator_user";
    REVOKE ALL ON SCHEMA :"db_schema" FROM PUBLIC;
    GRANT USAGE ON SCHEMA :"db_schema" TO :"app_user";

    -- 7. Safe search_path defaults (app schema first, public for extensions like btree_gist)
    SELECT set_config('ism.migrator', :'migrator_user', false);
    SELECT set_config('ism.app', :'app_user', false);
    SELECT set_config('ism.schema', :'db_schema', false);
    DO $$
    DECLARE
        v_migrator text := current_setting('ism.migrator');
        v_app text := current_setting('ism.app');
        v_schema text := current_setting('ism.schema');
    BEGIN
        EXECUTE format('ALTER ROLE %I SET search_path TO %I, public', v_migrator, v_schema);
        EXECUTE format('ALTER ROLE %I SET search_path TO %I, public', v_app, v_schema);
    END $$;

    -- 8. Ensure app runtime role gets read-only access to public for extension types/operators
    GRANT USAGE ON SCHEMA public TO :"app_user";
    GRANT USAGE ON SCHEMA public TO :"migrator_user";
EOSQL

echo "iSM Timetables PostgreSQL roles and btree_gist extension initialized."
