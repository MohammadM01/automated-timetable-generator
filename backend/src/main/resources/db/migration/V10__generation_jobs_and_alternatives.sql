-- =============================================================================
-- iSM Timetables — V10 Production Asynchronous Generation Jobs & Alternatives
-- =============================================================================
-- Scope: Phase 15.5 — Durable PostgreSQL-backed generation job queue, leases,
--   fencing tokens, idempotency, one-active-job-per-school protection, and
--   immutable independently validated timetable alternatives.
--
-- Notes:
--   - Uses composite tenant FKs (school_id, academic_year_id, id) so cross-tenant
--     or cross-year references are impossible in PostgreSQL.
--   - uq_gj_one_active_per_school enforces max 1 active generation per school at DB level.
--   - ck_gja_valid & ck_gja_zero_violations guarantee PostgreSQL itself rejects any
--     unvalidated or hard-violating timetable alternative.
--   - Runtime role receives INSERT/SELECT/UPDATE on generation_jobs and
--     SELECT/INSERT only on immutable generation_job_alternatives (no DDL/DELETE).
-- =============================================================================

CREATE TABLE "${appSchema}".generation_jobs (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  requested_by_user_id uuid NOT NULL,
  idempotency_key varchar(128) NULL,
  request_fingerprint char(64) NOT NULL,
  execution_mode varchar(40) NOT NULL,
  requested_alternatives smallint NOT NULL,
  time_budget_seconds integer NOT NULL,
  random_seed bigint NOT NULL,
  snapshot_config_revision bigint NOT NULL,
  snapshot_calendar_revision bigint NOT NULL,
  snapshot_schema_version integer NOT NULL DEFAULT 1,
  input_snapshot_json jsonb NOT NULL,
  status varchar(24) NOT NULL,
  termination_reason varchar(40) NULL,
  stage varchar(32) NOT NULL DEFAULT 'QUEUED',
  attempt_count integer NOT NULL DEFAULT 0,
  max_attempts integer NOT NULL DEFAULT 3,
  worker_id varchar(128) NULL,
  lease_token uuid NULL,
  heartbeat_at timestamptz NULL,
  lease_expires_at timestamptz NULL,
  cancel_requested_at timestamptz NULL,
  started_at timestamptz NULL,
  completed_at timestamptz NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  returned_alternatives smallint NOT NULL DEFAULT 0,
  duplicates_rejected integer NOT NULL DEFAULT 0,
  invalid_candidates_rejected integer NOT NULL DEFAULT 0,
  time_to_first_feasible_ms bigint NULL,
  total_duration_ms bigint NULL,
  avg_pairwise_diversity_pct numeric(6,2) NULL,
  min_pairwise_diversity_pct numeric(6,2) NULL,
  failure_code varchar(64) NULL,
  safe_message varchar(400) NULL,
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_generation_jobs PRIMARY KEY (id),
  CONSTRAINT fk_gj_year
    FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT uq_gj_tenant_anchor UNIQUE (school_id, academic_year_id, id),
  CONSTRAINT ck_gj_idem_non_blank CHECK (idempotency_key IS NULL OR char_length(btrim(idempotency_key)) >= 1),
  CONSTRAINT ck_gj_exec_mode CHECK (execution_mode IN ('FEASIBILITY_ONLY', 'TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE')),
  CONSTRAINT ck_gj_req_alts CHECK (requested_alternatives BETWEEN 1 AND 5),
  CONSTRAINT ck_gj_budget CHECK (time_budget_seconds BETWEEN 1 AND 300),
  CONSTRAINT ck_gj_rev_non_neg CHECK (snapshot_config_revision >= 0 AND snapshot_calendar_revision >= 0),
  CONSTRAINT ck_gj_schema_ver CHECK (snapshot_schema_version >= 1),
  CONSTRAINT ck_gj_status CHECK (status IN (
    'QUEUED', 'RUNNING', 'CANCEL_REQUESTED', 'CANCELLED',
    'SUCCEEDED', 'PARTIALLY_SUCCEEDED', 'INFEASIBLE', 'TIMED_OUT', 'FAILED'
  )),
  CONSTRAINT ck_gj_termination_reason CHECK (termination_reason IS NULL OR termination_reason IN (
    'NATURAL_COMPLETION', 'TIME_LIMIT_EXCEEDED', 'EXHAUSTED_SEARCH_SPACE',
    'CANCELLED_BY_USER', 'INVALID_INPUT', 'SOLVER_ERROR', 'WORKER_CRASH_EXHAUSTED'
  )),
  CONSTRAINT ck_gj_stage CHECK (stage IN (
    'QUEUED', 'VALIDATING_INPUT', 'SOLVING', 'OPTIMIZING',
    'VALIDATING_OUTPUT', 'PERSISTING', 'DONE'
  )),
  CONSTRAINT ck_gj_attempts CHECK (attempt_count >= 0 AND max_attempts BETWEEN 1 AND 10),
  CONSTRAINT ck_gj_ret_alts CHECK (returned_alternatives BETWEEN 0 AND 5 AND returned_alternatives <= requested_alternatives),
  CONSTRAINT ck_gj_rej_non_neg CHECK (duplicates_rejected >= 0 AND invalid_candidates_rejected >= 0),
  CONSTRAINT ck_gj_version_lock CHECK (version_lock >= 0)
);

-- DB-enforced single active generation job per school
CREATE UNIQUE INDEX uq_gj_one_active_per_school
  ON "${appSchema}".generation_jobs (school_id)
  WHERE status IN ('QUEUED', 'RUNNING', 'CANCEL_REQUESTED');

-- Scoped idempotency key uniqueness
CREATE UNIQUE INDEX uq_gj_school_idempotency
  ON "${appSchema}".generation_jobs (school_id, idempotency_key)
  WHERE idempotency_key IS NOT NULL;

-- Queue claiming, crash recovery, and tenant history pagination indexes
CREATE INDEX ix_gj_claim_queue
  ON "${appSchema}".generation_jobs (created_at ASC, id ASC)
  WHERE status = 'QUEUED';

CREATE INDEX ix_gj_lease_recovery
  ON "${appSchema}".generation_jobs (lease_expires_at ASC)
  WHERE status IN ('RUNNING', 'CANCEL_REQUESTED');

CREATE INDEX ix_gj_school_history
  ON "${appSchema}".generation_jobs (school_id, created_at DESC, id DESC);

CREATE TABLE "${appSchema}".generation_job_alternatives (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  job_id uuid NOT NULL,
  alternative_code varchar(16) NOT NULL,
  rank smallint NOT NULL,
  seed bigint NOT NULL,
  canonical_hash char(64) NOT NULL,
  solver_status varchar(32) NOT NULL,
  optimal_proven boolean NOT NULL,
  validation_valid boolean NOT NULL,
  hard_violation_count integer NOT NULL,
  quality_score bigint NULL,
  initial_quality_score bigint NULL,
  generation_duration_ms bigint NOT NULL,
  mutable_lesson_count integer NOT NULL,
  min_changed_placements integer NOT NULL,
  min_diversity_pct numeric(6,2) NOT NULL,
  avg_diversity_pct numeric(6,2) NOT NULL,
  quality_breakdown_json jsonb NOT NULL,
  placements_json jsonb NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_generation_job_alternatives PRIMARY KEY (id),
  CONSTRAINT fk_gja_job
    FOREIGN KEY (school_id, academic_year_id, job_id)
    REFERENCES "${appSchema}".generation_jobs (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT uq_gja_job_rank UNIQUE (job_id, rank),
  CONSTRAINT uq_gja_job_hash UNIQUE (job_id, canonical_hash),
  CONSTRAINT uq_gja_school_alt UNIQUE (school_id, id),
  CONSTRAINT ck_gja_rank CHECK (rank BETWEEN 1 AND 5),
  CONSTRAINT ck_gja_valid CHECK (validation_valid = true),
  CONSTRAINT ck_gja_zero_violations CHECK (hard_violation_count = 0),
  CONSTRAINT ck_gja_dur_non_neg CHECK (generation_duration_ms >= 0),
  CONSTRAINT ck_gja_mutable_non_neg CHECK (mutable_lesson_count >= 0 AND min_changed_placements >= 0)
);

CREATE INDEX ix_gja_job_rank
  ON "${appSchema}".generation_job_alternatives (job_id, rank ASC);

-- Explicit least-privilege grants
REVOKE ALL ON TABLE "${appSchema}".generation_jobs FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".generation_job_alternatives FROM PUBLIC, "${appRuntimeRole}";

GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".generation_jobs TO "${appRuntimeRole}";
GRANT SELECT, INSERT ON TABLE "${appSchema}".generation_job_alternatives TO "${appRuntimeRole}";
