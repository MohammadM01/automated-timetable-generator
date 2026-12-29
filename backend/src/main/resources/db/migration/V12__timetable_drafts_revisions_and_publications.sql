-- =============================================================================
-- iSM Timetables — V12 Timetable Drafts, Compact Revisions & Immutable Publications
-- =============================================================================
-- Storage trade-off:
--   - timetable_versions holds ONE input_snapshot_json, ONE display_metadata_json,
--     and ONE current_placements_json for O(1) reads of the active state.
--   - timetable_revisions stores ONLY compact 1-2 lesson deltas (before/after)
--     plus resulting validated quality score and canonical hash.
--     Undo/redo applies deltas in-memory, re-runs IndependentScheduleValidator,
--     and commits atomically under optimistic version_lock (ETag / If-Match).
--   - A new edit after undo marks superseded redo revisions is_active_branch=false
--     without deleting audit history.
--   - uq_tv_one_current_published guarantees at most ONE active PUBLISHED
--     timetable per (school_id, academic_year_id) directly in PostgreSQL.
--   - Trigger trg_tv_immutable_published prevents mutating placements/snapshots
--     or reverting PUBLISHED/SUPERSEDED rows back to DRAFT.
-- =============================================================================

CREATE TABLE "${appSchema}".timetable_versions (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  version_number integer NOT NULL,
  name varchar(120) NOT NULL,
  status varchar(20) NOT NULL,
  source_job_id uuid NULL,
  source_alternative_id uuid NULL,
  source_alternative_code varchar(32) NULL,
  source_version_id uuid NULL,
  snapshot_config_revision bigint NOT NULL,
  snapshot_calendar_revision bigint NOT NULL,
  input_snapshot_json jsonb NOT NULL,
  display_metadata_json jsonb NULL,
  current_placements_json jsonb NOT NULL,
  canonical_hash char(64) NOT NULL,
  quality_score bigint NULL,
  quality_breakdown_json jsonb NOT NULL,
  validation_valid boolean NOT NULL DEFAULT true,
  hard_violation_count integer NOT NULL DEFAULT 0,
  total_lessons integer NOT NULL,
  total_periods integer NOT NULL,
  current_revision_no integer NOT NULL DEFAULT 0,
  max_revision_no integer NOT NULL DEFAULT 0,
  manual_edit_count integer NOT NULL DEFAULT 0,
  created_by_user_id uuid NOT NULL,
  created_by_name varchar(120) NOT NULL,
  published_by_user_id uuid NULL,
  published_by_name varchar(120) NULL,
  published_at timestamptz NULL,
  superseded_at timestamptz NULL,
  publication_note varchar(400) NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_timetable_versions PRIMARY KEY (id),
  CONSTRAINT fk_tv_year
    FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT uq_tv_school_id UNIQUE (school_id, id),
  CONSTRAINT uq_tv_year_verno UNIQUE (school_id, academic_year_id, version_number),
  CONSTRAINT ck_tv_name_non_blank CHECK (char_length(btrim(name)) >= 2),
  CONSTRAINT ck_tv_status CHECK (status IN ('DRAFT', 'PUBLISHED', 'SUPERSEDED')),
  CONSTRAINT ck_tv_verno_pos CHECK (version_number >= 1),
  CONSTRAINT ck_tv_valid CHECK (validation_valid = true),
  CONSTRAINT ck_tv_zero_violations CHECK (hard_violation_count = 0),
  CONSTRAINT ck_tv_revs_non_neg CHECK (current_revision_no >= 0 AND max_revision_no >= current_revision_no AND manual_edit_count >= 0),
  CONSTRAINT ck_tv_counts_non_neg CHECK (total_lessons >= 0 AND total_periods >= 0),
  CONSTRAINT ck_tv_version_lock CHECK (version_lock >= 0),
  CONSTRAINT ck_tv_pub_fields CHECK (
    (status = 'DRAFT' AND published_at IS NULL)
    OR (status IN ('PUBLISHED', 'SUPERSEDED') AND published_at IS NOT NULL)
  )
);

-- At most ONE active PUBLISHED timetable per (school, academic_year)
CREATE UNIQUE INDEX uq_tv_one_current_published
  ON "${appSchema}".timetable_versions (school_id, academic_year_id)
  WHERE status = 'PUBLISHED';

CREATE INDEX ix_tv_school_year_updated
  ON "${appSchema}".timetable_versions (school_id, academic_year_id, updated_at DESC, id DESC);

CREATE TABLE "${appSchema}".timetable_revisions (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  timetable_version_id uuid NOT NULL,
  revision_no integer NOT NULL,
  action_type varchar(24) NOT NULL,
  idempotency_key varchar(128) NULL,
  is_active_branch boolean NOT NULL DEFAULT true,
  summary_message varchar(300) NOT NULL,
  before_lessons_json jsonb NOT NULL,
  after_lessons_json jsonb NOT NULL,
  canonical_hash char(64) NOT NULL,
  quality_score bigint NULL,
  quality_delta bigint NULL,
  actor_user_id uuid NOT NULL,
  actor_name varchar(120) NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_timetable_revisions PRIMARY KEY (id),
  CONSTRAINT fk_tr_version
    FOREIGN KEY (school_id, timetable_version_id)
    REFERENCES "${appSchema}".timetable_versions (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT uq_tr_ver_revno UNIQUE (timetable_version_id, revision_no),
  CONSTRAINT ck_tr_action CHECK (action_type IN ('INITIAL', 'MOVE', 'SWAP', 'DUPLICATE', 'RESTORE', 'PUBLISH')),
  CONSTRAINT ck_tr_revno_non_neg CHECK (revision_no >= 0)
);

CREATE UNIQUE INDEX uq_tr_version_idem
  ON "${appSchema}".timetable_revisions (timetable_version_id, idempotency_key)
  WHERE idempotency_key IS NOT NULL;

CREATE INDEX ix_tr_version_branch
  ON "${appSchema}".timetable_revisions (timetable_version_id, revision_no ASC)
  WHERE is_active_branch = true;

-- Enforce immutability of PUBLISHED / SUPERSEDED timetable content at the DB level
CREATE OR REPLACE FUNCTION "${appSchema}".fn_protect_immutable_timetable_version()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' AND OLD.status IN ('PUBLISHED', 'SUPERSEDED') THEN
    RAISE EXCEPTION 'Cannot delete immutable published/superseded timetable version %', OLD.id;
  END IF;
  IF TG_OP = 'UPDATE' AND OLD.status IN ('PUBLISHED', 'SUPERSEDED') THEN
    IF NEW.current_placements_json IS DISTINCT FROM OLD.current_placements_json
       OR NEW.input_snapshot_json IS DISTINCT FROM OLD.input_snapshot_json
       OR NEW.display_metadata_json IS DISTINCT FROM OLD.display_metadata_json
       OR NEW.canonical_hash IS DISTINCT FROM OLD.canonical_hash
       OR NEW.snapshot_config_revision IS DISTINCT FROM OLD.snapshot_config_revision
       OR NEW.snapshot_calendar_revision IS DISTINCT FROM OLD.snapshot_calendar_revision THEN
      RAISE EXCEPTION 'Cannot mutate placements or snapshot of immutable timetable version %', OLD.id;
    END IF;
    IF OLD.status = 'SUPERSEDED' AND NEW.status <> 'SUPERSEDED' THEN
      RAISE EXCEPTION 'Cannot change status of superseded timetable version %', OLD.id;
    END IF;
    IF OLD.status = 'PUBLISHED' AND NEW.status NOT IN ('PUBLISHED', 'SUPERSEDED') THEN
      RAISE EXCEPTION 'Published timetable version % can only transition to SUPERSEDED', OLD.id;
    END IF;
  END IF;
  RETURN NEW;
END;
$$;

CREATE TRIGGER trg_tv_immutable_published
  BEFORE UPDATE OR DELETE ON "${appSchema}".timetable_versions
  FOR EACH ROW EXECUTE FUNCTION "${appSchema}".fn_protect_immutable_timetable_version();

-- Explicit least-privilege grants (runtime role: no DELETE on versions/revisions!)
REVOKE ALL ON TABLE "${appSchema}".timetable_versions FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".timetable_revisions FROM PUBLIC, "${appRuntimeRole}";

GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".timetable_versions TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".timetable_revisions TO "${appRuntimeRole}";
