-- =============================================================================
-- Flyway V13: Excel Import Staging Batches & Automated School Onboarding
-- =============================================================================
-- Preserves V1-V12 strictly untouched. Stores validated, formula-free JSONB
-- import payloads bound to school_id, content_sha256, and base_config_revision.
-- Runtime role receives SELECT, INSERT, UPDATE only (no DELETE).
-- =============================================================================

CREATE TABLE "${appSchema}".import_batches (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  created_by_user_id uuid NOT NULL,
  idempotency_key varchar(120) NULL,
  file_name varchar(200) NOT NULL,
  content_sha256 char(64) NOT NULL,
  scope varchar(40) NOT NULL,
  conflict_mode varchar(30) NOT NULL DEFAULT 'CREATE_ONLY',
  base_config_revision bigint NOT NULL,
  status varchar(24) NOT NULL,
  mapping_json jsonb NOT NULL DEFAULT '{}'::jsonb,
  summary_json jsonb NOT NULL DEFAULT '{}'::jsonb,
  errors_json jsonb NOT NULL DEFAULT '[]'::jsonb,
  parsed_payload_json jsonb NOT NULL DEFAULT '{}'::jsonb,
  result_json jsonb NULL,
  version_lock bigint NOT NULL DEFAULT 0,
  committed_at timestamptz NULL,
  expires_at timestamptz NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_import_batches PRIMARY KEY (id),
  CONSTRAINT fk_ib_school
    FOREIGN KEY (school_id)
    REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT fk_ib_academic_year
    FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT ck_ib_scope CHECK (scope IN (
    'FULL_SCHOOL', 'CALENDAR', 'STANDARDS', 'DIVISIONS', 'SUBJECTS',
    'TEACHERS', 'WORKLOAD', 'AVAILABILITY', 'CURRICULUM',
    'ELIGIBILITY', 'ASSIGNMENTS', 'LOCKED_LESSONS'
  )),
  CONSTRAINT ck_ib_conflict_mode CHECK (conflict_mode IN ('CREATE_ONLY', 'CREATE_AND_UPDATE')),
  CONSTRAINT ck_ib_status CHECK (status IN (
    'NEEDS_MAPPING', 'VALIDATED', 'VALIDATION_FAILED', 'COMMITTED', 'EXPIRED', 'CANCELLED'
  )),
  CONSTRAINT ck_ib_rev_non_neg CHECK (base_config_revision >= 0)
);

CREATE UNIQUE INDEX uq_ib_school_idem
  ON "${appSchema}".import_batches (school_id, idempotency_key)
  WHERE idempotency_key IS NOT NULL;

CREATE INDEX ix_ib_school_year_created
  ON "${appSchema}".import_batches (school_id, academic_year_id, created_at DESC);

REVOKE ALL ON TABLE "${appSchema}".import_batches FROM PUBLIC, "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".import_batches TO "${appRuntimeRole}";
