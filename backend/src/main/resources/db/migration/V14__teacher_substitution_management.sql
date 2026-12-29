-- =============================================================================
-- Flyway V14: Automatic Teacher Substitution Management
-- =============================================================================
-- Preserves V1-V13 strictly untouched. Stores date-specific teacher absences,
-- substitution policies, plans bound to immutable published timetable versions,
-- and conflict-free slot-level substitution assignments.
-- Private absence notes stay strictly isolated from distributed reports.
-- =============================================================================

CREATE TABLE "${appSchema}".substitution_policies (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  eligibility_mode varchar(36) NOT NULL DEFAULT 'SAME_SUBJECT',
  allow_principal_substitution boolean NOT NULL DEFAULT false,
  respect_protected_free_periods boolean NOT NULL DEFAULT true,
  max_substitutions_per_day smallint NOT NULL DEFAULT 2,
  max_substitutions_per_week smallint NOT NULL DEFAULT 6,
  weight_subject_match smallint NOT NULL DEFAULT 40,
  weight_class_familiarity smallint NOT NULL DEFAULT 20,
  weight_recent_sub_load smallint NOT NULL DEFAULT 25,
  weight_daily_load smallint NOT NULL DEFAULT 15,
  weight_consecutive smallint NOT NULL DEFAULT 15,
  weight_free_time smallint NOT NULL DEFAULT 10,
  version_lock bigint NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_substitution_policies PRIMARY KEY (id),
  CONSTRAINT fk_subp_school FOREIGN KEY (school_id)
    REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT fk_subp_year FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT uq_subp_school_year UNIQUE (school_id, academic_year_id),
  CONSTRAINT ck_subp_elig CHECK (eligibility_mode IN (
    'SAME_SUBJECT_AND_STANDARD', 'SAME_SUBJECT', 'GENERAL_SUPERVISION'
  )),
  CONSTRAINT ck_subp_limits CHECK (max_substitutions_per_day >= 0 AND max_substitutions_per_week >= max_substitutions_per_day)
);

CREATE TABLE "${appSchema}".teacher_absences (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  teacher_id uuid NOT NULL,
  start_date date NOT NULL,
  end_date date NOT NULL,
  scope varchar(24) NOT NULL DEFAULT 'FULL_DAY',
  slot_ids_jsonb jsonb NOT NULL DEFAULT '[]'::jsonb,
  category varchar(24) NOT NULL DEFAULT 'SICK',
  private_notes varchar(500) NULL,
  status varchar(16) NOT NULL DEFAULT 'ACTIVE',
  created_by_user_id uuid NOT NULL,
  cancelled_by_user_id uuid NULL,
  cancelled_at timestamptz NULL,
  version_lock bigint NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_teacher_absences PRIMARY KEY (id),
  CONSTRAINT fk_ta_school FOREIGN KEY (school_id)
    REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT fk_ta_year FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_ta_teacher FOREIGN KEY (school_id, teacher_id)
    REFERENCES "${appSchema}".teachers (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT ck_ta_dates CHECK (end_date >= start_date),
  CONSTRAINT ck_ta_scope CHECK (scope IN ('FULL_DAY', 'SELECTED_PERIODS')),
  CONSTRAINT ck_ta_category CHECK (category IN ('SICK', 'CASUAL', 'OFFICIAL_DUTY', 'TRAINING', 'PERSONAL', 'OTHER')),
  CONSTRAINT ck_ta_status CHECK (status IN ('ACTIVE', 'CANCELLED'))
);

CREATE INDEX ix_ta_school_year_dates
  ON "${appSchema}".teacher_absences (school_id, academic_year_id, start_date, end_date)
  WHERE status = 'ACTIVE';

CREATE INDEX ix_ta_school_teacher_dates
  ON "${appSchema}".teacher_absences (school_id, teacher_id, start_date, end_date);

CREATE TABLE "${appSchema}".substitution_plans (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  plan_date date NOT NULL,
  published_version_id uuid NOT NULL,
  plan_status varchar(20) NOT NULL DEFAULT 'DRAFT',
  idempotency_key varchar(120) NULL,
  total_affected_periods integer NOT NULL DEFAULT 0,
  covered_periods integer NOT NULL DEFAULT 0,
  uncovered_periods integer NOT NULL DEFAULT 0,
  solver_duration_ms bigint NOT NULL DEFAULT 0,
  eligibility_mode varchar(36) NOT NULL,
  confirmed_by_user_id uuid NULL,
  confirmed_at timestamptz NULL,
  review_reason varchar(240) NULL,
  version_lock bigint NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_substitution_plans PRIMARY KEY (id),
  CONSTRAINT fk_spl_school FOREIGN KEY (school_id)
    REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT fk_spl_year FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_spl_pub_version FOREIGN KEY (school_id, published_version_id)
    REFERENCES "${appSchema}".timetable_versions (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT uq_spl_school_year_date UNIQUE (school_id, academic_year_id, plan_date),
  CONSTRAINT ck_spl_status CHECK (plan_status IN ('DRAFT', 'CONFIRMED', 'NEEDS_REVIEW', 'ARCHIVED')),
  CONSTRAINT ck_spl_counts CHECK (
    total_affected_periods >= 0 AND covered_periods >= 0 AND uncovered_periods >= 0
  )
);

CREATE UNIQUE INDEX uq_spl_school_idem
  ON "${appSchema}".substitution_plans (school_id, idempotency_key)
  WHERE idempotency_key IS NOT NULL;

CREATE INDEX ix_spl_school_year_date_desc
  ON "${appSchema}".substitution_plans (school_id, academic_year_id, plan_date DESC);

CREATE TABLE "${appSchema}".substitution_assignments (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  plan_id uuid NOT NULL,
  plan_date date NOT NULL,
  published_version_id uuid NOT NULL,
  block_group_id uuid NOT NULL,
  class_section_id uuid NOT NULL,
  subject_id uuid NOT NULL,
  original_teacher_id uuid NOT NULL,
  substitute_teacher_id uuid NULL,
  time_slot_id uuid NOT NULL,
  teaching_sequence_no smallint NOT NULL,
  duration_periods smallint NOT NULL DEFAULT 1,
  assignment_status varchar(20) NOT NULL DEFAULT 'SUGGESTED',
  source varchar(12) NOT NULL DEFAULT 'AUTO',
  locked boolean NOT NULL DEFAULT false,
  eligibility_tier varchar(36) NOT NULL DEFAULT 'NONE',
  score integer NOT NULL DEFAULT 0,
  explanation varchar(300) NOT NULL DEFAULT '',
  version_lock bigint NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_substitution_assignments PRIMARY KEY (id),
  CONSTRAINT fk_sa_school FOREIGN KEY (school_id)
    REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT fk_sa_plan FOREIGN KEY (plan_id)
    REFERENCES "${appSchema}".substitution_plans (id) ON DELETE RESTRICT,
  CONSTRAINT ck_sa_duration CHECK (duration_periods IN (1, 2)),
  CONSTRAINT ck_sa_status CHECK (assignment_status IN ('SUGGESTED', 'CONFIRMED', 'UNCOVERED', 'CANCELLED')),
  CONSTRAINT ck_sa_source CHECK (source IN ('AUTO', 'MANUAL')),
  CONSTRAINT ck_sa_not_self CHECK (substitute_teacher_id IS NULL OR substitute_teacher_id <> original_teacher_id)
);

CREATE UNIQUE INDEX uq_sa_sub_slot_active
  ON "${appSchema}".substitution_assignments (school_id, plan_date, substitute_teacher_id, time_slot_id)
  WHERE substitute_teacher_id IS NOT NULL AND assignment_status IN ('SUGGESTED', 'CONFIRMED');

CREATE UNIQUE INDEX uq_sa_class_slot_active
  ON "${appSchema}".substitution_assignments (school_id, plan_date, class_section_id, time_slot_id)
  WHERE assignment_status IN ('SUGGESTED', 'CONFIRMED', 'UNCOVERED');

CREATE INDEX ix_sa_plan_status
  ON "${appSchema}".substitution_assignments (school_id, plan_id, assignment_status);

CREATE INDEX ix_sa_school_sub_date
  ON "${appSchema}".substitution_assignments (school_id, substitute_teacher_id, plan_date DESC)
  WHERE substitute_teacher_id IS NOT NULL AND assignment_status = 'CONFIRMED';

REVOKE ALL ON TABLE "${appSchema}".substitution_policies FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".teacher_absences FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".substitution_plans FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".substitution_assignments FROM PUBLIC, "${appRuntimeRole}";

GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".substitution_policies TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".teacher_absences TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".substitution_plans TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".substitution_assignments TO "${appRuntimeRole}";
