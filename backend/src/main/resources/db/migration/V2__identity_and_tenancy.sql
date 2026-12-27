-- =============================================================================
-- iSM Timetables — V2 Identity, Tenancy, Onboarding Settings & Audit Events
-- =============================================================================
-- Scope: Phase 9 vertical slice only.
--   Creates: users, schools, school_settings, school_memberships, audit_events.
--   Does NOT create deferred tables (password_reset_tokens, school_assets,
--   teachers, academic calendar, assignments, generation, timetable).
--
-- Privilege tightening (overrides V1 default DML grants explicitly):
--   - users, schools, school_settings, school_memberships: SELECT, INSERT, UPDATE only (no DELETE).
--   - audit_events: SELECT, INSERT only (append-only; runtime cannot UPDATE/DELETE).
-- =============================================================================

CREATE TABLE "${appSchema}".users (
  id uuid NOT NULL,
  email varchar(254) NOT NULL,
  password_hash varchar(255) NOT NULL,
  display_name varchar(120) NOT NULL,
  is_active boolean NOT NULL DEFAULT true,
  last_login_at timestamptz NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_users PRIMARY KEY (id),
  CONSTRAINT ck_users_email_normalized CHECK (email = lower(btrim(email)) AND char_length(email) >= 3),
  CONSTRAINT ck_users_display_name_len CHECK (char_length(btrim(display_name)) >= 2),
  CONSTRAINT ck_users_version_lock_non_neg CHECK (version_lock >= 0)
);

CREATE UNIQUE INDEX uq_users_email_lower
  ON "${appSchema}".users (lower(email));

CREATE TABLE "${appSchema}".schools (
  id uuid NOT NULL,
  name varchar(160) NOT NULL,
  timezone varchar(64) NOT NULL DEFAULT 'Asia/Kolkata',
  status varchar(20) NOT NULL DEFAULT 'ACTIVE',
  scheduling_config_revision bigint NOT NULL DEFAULT 1,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_schools PRIMARY KEY (id),
  CONSTRAINT ck_schools_name_len CHECK (char_length(btrim(name)) >= 2),
  CONSTRAINT ck_schools_timezone_non_blank CHECK (char_length(btrim(timezone)) >= 1),
  CONSTRAINT ck_schools_status CHECK (status IN ('ACTIVE', 'SUSPENDED', 'CLOSED')),
  CONSTRAINT ck_schools_config_rev_non_neg CHECK (scheduling_config_revision >= 0),
  CONSTRAINT ck_schools_version_lock_non_neg CHECK (version_lock >= 0)
);

CREATE TABLE "${appSchema}".school_settings (
  school_id uuid NOT NULL,
  unused_slot_policy varchar(30) NOT NULL DEFAULT 'PREFER_END_OF_DAY',
  break_resets_consecutive boolean NOT NULL DEFAULT true,
  max_active_generation_jobs smallint NOT NULL DEFAULT 1,
  default_time_budget_seconds integer NOT NULL DEFAULT 90,
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_school_settings PRIMARY KEY (school_id),
  CONSTRAINT fk_school_settings_school
    FOREIGN KEY (school_id) REFERENCES "${appSchema}".schools (id) ON DELETE CASCADE,
  CONSTRAINT ck_ss_unused_slot_policy
    CHECK (unused_slot_policy IN ('REQUIRE_FULL', 'ALLOW_FREE', 'PREFER_END_OF_DAY')),
  CONSTRAINT ck_ss_max_active_jobs CHECK (max_active_generation_jobs BETWEEN 1 AND 5),
  CONSTRAINT ck_ss_default_budget CHECK (default_time_budget_seconds BETWEEN 10 AND 600),
  CONSTRAINT ck_ss_version_lock_non_neg CHECK (version_lock >= 0)
);

CREATE TABLE "${appSchema}".school_memberships (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  user_id uuid NOT NULL,
  role varchar(30) NOT NULL DEFAULT 'PRINCIPAL',
  is_active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now(),
  revoked_at timestamptz NULL,
  CONSTRAINT pk_school_memberships PRIMARY KEY (id),
  CONSTRAINT fk_sm_school
    FOREIGN KEY (school_id) REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT fk_sm_user
    FOREIGN KEY (user_id) REFERENCES "${appSchema}".users (id) ON DELETE RESTRICT,
  CONSTRAINT uq_sm_school_user UNIQUE (school_id, user_id),
  CONSTRAINT uq_sm_school_id UNIQUE (school_id, id),
  CONSTRAINT ck_sm_role
    CHECK (role IN ('PRINCIPAL', 'COORDINATOR', 'SCHOOL_ADMIN', 'TEACHER')),
  CONSTRAINT ck_sm_revoked_state
    CHECK ((is_active = true AND revoked_at IS NULL) OR (is_active = false AND revoked_at IS NOT NULL))
);

CREATE INDEX ix_sm_user_active
  ON "${appSchema}".school_memberships (user_id)
  WHERE is_active = true;

CREATE TABLE "${appSchema}".audit_events (
  id uuid NOT NULL,
  school_id uuid NULL,
  actor_user_id uuid NULL,
  action varchar(64) NOT NULL,
  entity_type varchar(48) NOT NULL,
  entity_id uuid NULL,
  correlation_id varchar(64) NOT NULL,
  outcome varchar(20) NOT NULL DEFAULT 'SUCCESS',
  safe_metadata_jsonb jsonb NOT NULL DEFAULT '{}'::jsonb,
  occurred_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_audit_events PRIMARY KEY (id),
  CONSTRAINT fk_audit_school
    FOREIGN KEY (school_id) REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT ck_audit_outcome CHECK (outcome IN ('SUCCESS', 'DENIED', 'FAILED')),
  CONSTRAINT ck_audit_tenant_or_auth CHECK (school_id IS NOT NULL OR action LIKE 'AUTH_%')
);

CREATE INDEX ix_audit_school_occurred
  ON "${appSchema}".audit_events (school_id, occurred_at DESC);

CREATE INDEX ix_audit_entity_occurred
  ON "${appSchema}".audit_events (school_id, entity_type, entity_id, occurred_at DESC);

-- Explicit least-privilege overrides for runtime role
REVOKE ALL ON TABLE "${appSchema}".users FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".schools FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".school_settings FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".school_memberships FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".audit_events FROM PUBLIC, "${appRuntimeRole}";

GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".users TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".schools TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".school_settings TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".school_memberships TO "${appRuntimeRole}";

-- Audit events are strictly append-only for the runtime role
GRANT SELECT, INSERT ON TABLE "${appSchema}".audit_events TO "${appRuntimeRole}";
