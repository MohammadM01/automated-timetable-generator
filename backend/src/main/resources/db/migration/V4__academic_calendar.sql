-- =============================================================================
-- iSM Timetables — V4 School Profile Extensions, Settings Alignment & Academic Calendar
-- =============================================================================
-- Scope: Phase 10 only.
--   - Extends schools with optional cosmetic profile columns (address, contact_email, contact_phone).
--   - Aligns school_settings with OpenAPI (ALLOW_FREE_PERIODS, default_max_consecutive_periods).
--   - Creates academic_years, academic_terms, working_day_layouts, time_slots.
--   - Enforces half-open [start, end) non-overlap via PostgreSQL btree_gist GiST exclusion
--     with second-level precision (no silent truncation).
--   - Marks sequence unique & overlap exclusion DEFERRABLE INITIALLY IMMEDIATE so
--     atomic swap-safe calendar replacement preserves stable slot UUIDs without
--     disabling constraints.
--   - Grants least-privilege DML explicitly to ${appRuntimeRole}.
-- =============================================================================

-- 1. Optional cosmetic school profile fields
ALTER TABLE "${appSchema}".schools
  ADD COLUMN address varchar(400) NULL,
  ADD COLUMN contact_email varchar(254) NULL,
  ADD COLUMN contact_phone varchar(32) NULL;

-- 2. Align school_settings with OpenAPI contract (preserve existing rows safely)
UPDATE "${appSchema}".school_settings
  SET unused_slot_policy = 'ALLOW_FREE_PERIODS'
  WHERE unused_slot_policy = 'ALLOW_FREE';

ALTER TABLE "${appSchema}".school_settings
  DROP CONSTRAINT ck_ss_unused_slot_policy,
  ADD CONSTRAINT ck_ss_unused_slot_policy
    CHECK (unused_slot_policy IN ('REQUIRE_FULL', 'ALLOW_FREE_PERIODS', 'PREFER_END_OF_DAY')),
  ADD COLUMN default_max_consecutive_periods smallint NOT NULL DEFAULT 3,
  ADD CONSTRAINT ck_ss_default_max_consecutive
    CHECK (default_max_consecutive_periods BETWEEN 1 AND 12);

-- 3. Academic Years
CREATE TABLE "${appSchema}".academic_years (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  label varchar(40) NOT NULL,
  start_date date NOT NULL,
  end_date date NOT NULL,
  status varchar(20) NOT NULL DEFAULT 'DRAFT',
  is_active boolean NOT NULL DEFAULT false,
  calendar_revision bigint NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_academic_years PRIMARY KEY (id),
  CONSTRAINT fk_academic_years_school
    FOREIGN KEY (school_id) REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT uq_academic_years_school_id UNIQUE (school_id, id),
  CONSTRAINT uq_academic_years_school_label UNIQUE (school_id, label),
  CONSTRAINT ck_ay_label_len CHECK (char_length(btrim(label)) >= 4),
  CONSTRAINT ck_ay_date_order CHECK (start_date < end_date),
  CONSTRAINT ck_ay_status CHECK (status IN ('DRAFT', 'ACTIVE', 'ARCHIVED')),
  CONSTRAINT ck_ay_active_matches_status CHECK (is_active = (status = 'ACTIVE')),
  CONSTRAINT ck_ay_calendar_rev_non_neg CHECK (calendar_revision >= 0),
  CONSTRAINT ck_ay_version_lock_non_neg CHECK (version_lock >= 0)
);

-- At most one ACTIVE academic year per school
CREATE UNIQUE INDEX uq_academic_years_one_active
  ON "${appSchema}".academic_years (school_id)
  WHERE is_active = true;

-- 4. Academic Terms
CREATE TABLE "${appSchema}".academic_terms (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  name varchar(60) NOT NULL,
  start_date date NOT NULL,
  end_date date NOT NULL,
  sort_order smallint NOT NULL DEFAULT 1,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_academic_terms PRIMARY KEY (id),
  CONSTRAINT fk_academic_terms_year
    FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE CASCADE,
  CONSTRAINT uq_academic_terms_school_year_id UNIQUE (school_id, academic_year_id, id),
  CONSTRAINT uq_academic_terms_school_year_name UNIQUE (school_id, academic_year_id, name),
  CONSTRAINT ck_at_name_len CHECK (char_length(btrim(name)) >= 2),
  CONSTRAINT ck_at_date_order CHECK (start_date < end_date),
  CONSTRAINT ck_at_sort_order CHECK (sort_order > 0)
);

-- 5. Working Day Layouts (ISO Monday=1 .. Sunday=7)
CREATE TABLE "${appSchema}".working_day_layouts (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  day_of_week smallint NOT NULL,
  is_working_day boolean NOT NULL DEFAULT true,
  teaching_period_count smallint NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_working_day_layouts PRIMARY KEY (id),
  CONSTRAINT fk_wdl_year
    FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE CASCADE,
  CONSTRAINT uq_wdl_school_year_id UNIQUE (school_id, academic_year_id, id),
  CONSTRAINT uq_wdl_school_year_dow UNIQUE (school_id, academic_year_id, day_of_week),
  CONSTRAINT ck_wdl_dow CHECK (day_of_week BETWEEN 1 AND 7),
  CONSTRAINT ck_wdl_teaching_count_non_neg CHECK (teaching_period_count >= 0),
  CONSTRAINT ck_wdl_non_working_zero_count CHECK (is_working_day = true OR teaching_period_count = 0)
);

-- 6. Time Slots (flexible normalized bell periods, breaks, assembly, blocked)
CREATE TABLE "${appSchema}".time_slots (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  working_day_layout_id uuid NOT NULL,
  sequence_no smallint NOT NULL,
  teaching_sequence_no smallint NULL,
  break_group_no integer NOT NULL DEFAULT 1,
  slot_type varchar(16) NOT NULL,
  label varchar(40) NOT NULL,
  start_time time NOT NULL,
  end_time time NOT NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_time_slots PRIMARY KEY (id),
  CONSTRAINT fk_ts_wdl
    FOREIGN KEY (school_id, academic_year_id, working_day_layout_id)
    REFERENCES "${appSchema}".working_day_layouts (school_id, academic_year_id, id) ON DELETE CASCADE,
  CONSTRAINT uq_ts_school_year_id UNIQUE (school_id, academic_year_id, id),
  CONSTRAINT uq_ts_day_sequence
    UNIQUE (school_id, academic_year_id, working_day_layout_id, sequence_no)
    DEFERRABLE INITIALLY IMMEDIATE,
  CONSTRAINT ck_ts_seq_pos CHECK (sequence_no > 0),
  CONSTRAINT ck_ts_slot_type
    CHECK (slot_type IN ('TEACHING', 'RECESS', 'LUNCH', 'ASSEMBLY', 'BLOCKED')),
  CONSTRAINT ck_ts_teaching_seq_matches_type
    CHECK (
      (slot_type = 'TEACHING' AND teaching_sequence_no IS NOT NULL AND teaching_sequence_no > 0)
      OR (slot_type <> 'TEACHING' AND teaching_sequence_no IS NULL)
    ),
  CONSTRAINT ck_ts_break_group_non_neg CHECK (break_group_no >= 0),
  CONSTRAINT ck_ts_label_non_blank CHECK (char_length(btrim(label)) >= 1),
  CONSTRAINT ck_ts_time_order CHECK (start_time < end_time),
  CONSTRAINT ex_time_slots_no_overlap
    EXCLUDE USING gist (
      school_id WITH =,
      academic_year_id WITH =,
      working_day_layout_id WITH =,
      int4range(
        (EXTRACT(HOUR FROM start_time)::int * 3600
          + EXTRACT(MINUTE FROM start_time)::int * 60
          + EXTRACT(SECOND FROM start_time)::int),
        (EXTRACT(HOUR FROM end_time)::int * 3600
          + EXTRACT(MINUTE FROM end_time)::int * 60
          + EXTRACT(SECOND FROM end_time)::int),
        '[)'
      ) WITH &&
    ) DEFERRABLE INITIALLY IMMEDIATE
);

CREATE INDEX ix_ts_day_lookup
  ON "${appSchema}".time_slots (school_id, academic_year_id, working_day_layout_id, sequence_no);

CREATE INDEX ix_at_year_dates
  ON "${appSchema}".academic_terms (school_id, academic_year_id, start_date);

-- Explicit least-privilege grants (override V1 defaults explicitly)
REVOKE ALL ON TABLE "${appSchema}".academic_years FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".academic_terms FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".working_day_layouts FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".time_slots FROM PUBLIC, "${appRuntimeRole}";

-- Academic years are archived, never hard-deleted by runtime
GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".academic_years TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".academic_terms TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".working_day_layouts TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".time_slots TO "${appRuntimeRole}";
