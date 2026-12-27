-- =============================================================================
-- iSM Timetables — V5 Teacher Management, Principal Profile, Workload & Availability
-- =============================================================================
-- Scope: Phase 11 only.
--   Creates:
--     - teachers (unified identity; optional user_id for principal profile; no login required)
--     - teacher_workload_policies (academic-year-specific caps/targets/free/consecutive)
--     - teacher_slot_preferences (sparse availability; supports durable whole-day blocks)
--   Defers: teacher_subject_eligibilities (requires subjects & standards), teaching_assignments.
--
-- Notes:
--   - V4 already exposes uq_ts_school_year_id and uq_wdl_school_year_id; zero V4 edits needed.
--   - Whole-day UNAVAILABLE/ADMIN_FREE_REQUIRED stores working_day_layout_id with time_slot_id NULL
--     so newly added slots on that day automatically inherit the block.
--   - Composite FKs use ON DELETE RESTRICT so calendar edits never silently drop availability.
-- =============================================================================

-- 1. Teachers (soft-deactivated; never hard-deleted by runtime)
CREATE TABLE "${appSchema}".teachers (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  user_id uuid NULL,
  teacher_code varchar(32) NULL,
  display_name varchar(120) NOT NULL,
  employment_type varchar(20) NOT NULL,
  is_principal_profile boolean NOT NULL DEFAULT false,
  is_active boolean NOT NULL DEFAULT true,
  availability_revision bigint NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_teachers PRIMARY KEY (id),
  CONSTRAINT fk_teachers_school
    FOREIGN KEY (school_id) REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT fk_teachers_user
    FOREIGN KEY (user_id) REFERENCES "${appSchema}".users (id) ON DELETE RESTRICT,
  CONSTRAINT uq_teachers_school_id UNIQUE (school_id, id),
  CONSTRAINT ck_teachers_name_non_blank CHECK (char_length(btrim(display_name)) >= 1),
  CONSTRAINT ck_teachers_code_normalized CHECK (
    teacher_code IS NULL OR (teacher_code = upper(btrim(teacher_code)) AND char_length(teacher_code) >= 1)
  ),
  CONSTRAINT ck_teachers_employment_type
    CHECK (employment_type IN ('FULL_TIME', 'PART_TIME', 'VISITING')),
  CONSTRAINT ck_teachers_avail_rev_non_neg CHECK (availability_revision >= 0),
  CONSTRAINT ck_teachers_version_lock_non_neg CHECK (version_lock >= 0)
);

CREATE UNIQUE INDEX uq_teachers_code_per_school
  ON "${appSchema}".teachers (school_id, lower(teacher_code))
  WHERE teacher_code IS NOT NULL;

CREATE UNIQUE INDEX uq_teachers_user_per_school
  ON "${appSchema}".teachers (school_id, user_id)
  WHERE user_id IS NOT NULL;

CREATE UNIQUE INDEX uq_teachers_one_principal_per_school
  ON "${appSchema}".teachers (school_id)
  WHERE is_principal_profile = true;

CREATE INDEX ix_teachers_school_active
  ON "${appSchema}".teachers (school_id, is_active, display_name);

-- 2. Academic-Year-Specific Teacher Workload Policies
CREATE TABLE "${appSchema}".teacher_workload_policies (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  teacher_id uuid NOT NULL,
  teaching_enabled boolean NOT NULL DEFAULT true,
  max_daily_periods smallint NOT NULL,
  max_weekly_periods smallint NOT NULL,
  exact_weekly_target smallint NULL,
  preferred_weekly_target smallint NULL,
  min_free_periods_per_day smallint NULL,
  min_free_periods_per_week smallint NULL,
  max_consecutive_periods smallint NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_teacher_workload_policies PRIMARY KEY (id),
  CONSTRAINT fk_twp_year
    FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_twp_teacher
    FOREIGN KEY (school_id, teacher_id)
    REFERENCES "${appSchema}".teachers (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT uq_twp_year_teacher UNIQUE (school_id, academic_year_id, teacher_id),
  CONSTRAINT ck_twp_max_daily_non_neg CHECK (max_daily_periods >= 0),
  CONSTRAINT ck_twp_max_weekly_non_neg CHECK (max_weekly_periods >= 0),
  CONSTRAINT ck_twp_exact_non_neg CHECK (exact_weekly_target IS NULL OR exact_weekly_target >= 0),
  CONSTRAINT ck_twp_pref_non_neg CHECK (preferred_weekly_target IS NULL OR preferred_weekly_target >= 0),
  CONSTRAINT ck_twp_min_free_day_non_neg CHECK (min_free_periods_per_day IS NULL OR min_free_periods_per_day >= 0),
  CONSTRAINT ck_twp_min_free_week_non_neg CHECK (min_free_periods_per_week IS NULL OR min_free_periods_per_week >= 0),
  CONSTRAINT ck_twp_max_consec_pos CHECK (max_consecutive_periods IS NULL OR max_consecutive_periods >= 1),
  CONSTRAINT ck_twp_disabled_zero CHECK (
    teaching_enabled = true
    OR (
      max_daily_periods = 0
      AND max_weekly_periods = 0
      AND (exact_weekly_target IS NULL OR exact_weekly_target = 0)
      AND (preferred_weekly_target IS NULL OR preferred_weekly_target = 0)
    )
  ),
  CONSTRAINT ck_twp_exact_le_max
    CHECK (exact_weekly_target IS NULL OR exact_weekly_target <= max_weekly_periods),
  CONSTRAINT ck_twp_pref_le_max
    CHECK (preferred_weekly_target IS NULL OR preferred_weekly_target <= max_weekly_periods),
  CONSTRAINT ck_twp_exact_pref_coherent
    CHECK (exact_weekly_target IS NULL OR preferred_weekly_target IS NULL OR exact_weekly_target = preferred_weekly_target),
  CONSTRAINT ck_twp_version_lock_non_neg CHECK (version_lock >= 0)
);

-- 3. Sparse Teacher Availability & Preferences (slot-level OR whole-day XOR)
CREATE TABLE "${appSchema}".teacher_slot_preferences (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  teacher_id uuid NOT NULL,
  time_slot_id uuid NULL,
  working_day_layout_id uuid NULL,
  preference_type varchar(24) NOT NULL,
  reason varchar(120) NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_teacher_slot_preferences PRIMARY KEY (id),
  CONSTRAINT fk_tsp_teacher
    FOREIGN KEY (school_id, teacher_id)
    REFERENCES "${appSchema}".teachers (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_tsp_time_slot
    FOREIGN KEY (school_id, academic_year_id, time_slot_id)
    REFERENCES "${appSchema}".time_slots (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_tsp_working_day
    FOREIGN KEY (school_id, academic_year_id, working_day_layout_id)
    REFERENCES "${appSchema}".working_day_layouts (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT ck_tsp_target_xor CHECK (
    (time_slot_id IS NOT NULL AND working_day_layout_id IS NULL)
    OR (time_slot_id IS NULL AND working_day_layout_id IS NOT NULL)
  ),
  CONSTRAINT ck_tsp_preference_type
    CHECK (preference_type IN ('UNAVAILABLE', 'PREFERRED', 'ADMIN_FREE_REQUIRED')),
  CONSTRAINT ck_tsp_day_hard_only
    CHECK (working_day_layout_id IS NULL OR preference_type IN ('UNAVAILABLE', 'ADMIN_FREE_REQUIRED'))
);

CREATE UNIQUE INDEX uq_tsp_teacher_slot
  ON "${appSchema}".teacher_slot_preferences (school_id, academic_year_id, teacher_id, time_slot_id)
  WHERE time_slot_id IS NOT NULL;

CREATE UNIQUE INDEX uq_tsp_teacher_day
  ON "${appSchema}".teacher_slot_preferences (school_id, academic_year_id, teacher_id, working_day_layout_id)
  WHERE working_day_layout_id IS NOT NULL;

CREATE INDEX ix_tsp_lookup
  ON "${appSchema}".teacher_slot_preferences (school_id, academic_year_id, teacher_id);

CREATE INDEX ix_tsp_slot_ref
  ON "${appSchema}".teacher_slot_preferences (school_id, academic_year_id, time_slot_id)
  WHERE time_slot_id IS NOT NULL;

CREATE INDEX ix_tsp_day_ref
  ON "${appSchema}".teacher_slot_preferences (school_id, academic_year_id, working_day_layout_id)
  WHERE working_day_layout_id IS NOT NULL;

-- Explicit least-privilege grants (override V1 defaults explicitly)
REVOKE ALL ON TABLE "${appSchema}".teachers FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".teacher_workload_policies FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".teacher_slot_preferences FROM PUBLIC, "${appRuntimeRole}";

GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".teachers TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".teacher_workload_policies TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".teacher_slot_preferences TO "${appRuntimeRole}";
