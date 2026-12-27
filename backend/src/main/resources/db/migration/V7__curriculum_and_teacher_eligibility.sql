-- =============================================================================
-- iSM Timetables — V7 Curriculum Catalogue, Requirements, Overrides & Teacher Eligibility
-- =============================================================================
-- Scope: Phase 13 only.
--   Creates:
--     - subjects (school-scoped reusable catalogue; NO physical DELETE by runtime)
--     - subject_requirements (STANDARD defaults & complete CLASS_OVERRIDE rows;
--       stores exact single_periods + double_blocks with DB-level BR-005 CHECK)
--     - teacher_subject_eligibilities (scoped qualifications; UNIQUE NULLS NOT DISTINCT)
--   Extends:
--     - standards.curriculum_revision (derived effective curriculum ETag dependency)
--     - class_sections.curriculum_revision (derived effective curriculum ETag dependency)
--     - teachers.eligibility_revision (eligibility replacement ETag)
--   Defers: teaching_assignments, subject_slot_preferences, triple blocks (FR-027).
--
-- Notes:
--   - Single + double blocks stored directly on subject_requirements so PostgreSQL
--     enforces weekly_periods = single_periods + (2 * double_blocks) directly at row level
--     without an extra join table or cross-row trigger.
--   - subject_requirements grants DELETE to runtime strictly so removing a CLASS_OVERRIDE
--     explicitly restores Standard inheritance (BR-023 / AC-033); STANDARD rows are soft-deactivated.
-- =============================================================================

-- Revision counters for composite/derived ETags
ALTER TABLE "${appSchema}".standards
  ADD COLUMN curriculum_revision bigint NOT NULL DEFAULT 0,
  ADD CONSTRAINT ck_standards_curr_rev_non_neg CHECK (curriculum_revision >= 0);

ALTER TABLE "${appSchema}".class_sections
  ADD COLUMN curriculum_revision bigint NOT NULL DEFAULT 0,
  ADD CONSTRAINT ck_cs_curr_rev_non_neg CHECK (curriculum_revision >= 0);

ALTER TABLE "${appSchema}".teachers
  ADD COLUMN eligibility_revision bigint NOT NULL DEFAULT 0,
  ADD CONSTRAINT ck_teachers_elig_rev_non_neg CHECK (eligibility_revision >= 0);

-- 1. Subjects (school-scoped reusable catalogue; soft-deactivated, never hard-deleted by runtime)
CREATE TABLE "${appSchema}".subjects (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  code varchar(24) NOT NULL,
  name varchar(100) NOT NULL,
  color_hex char(7) NOT NULL DEFAULT '#3B82F6',
  category varchar(24) NOT NULL,
  is_active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_subjects PRIMARY KEY (id),
  CONSTRAINT fk_subjects_school
    FOREIGN KEY (school_id) REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT uq_subjects_school_id UNIQUE (school_id, id),
  CONSTRAINT ck_subjects_code_normalized CHECK (
    code = upper(btrim(code)) AND char_length(code) >= 1
  ),
  CONSTRAINT ck_subjects_name_non_blank CHECK (
    name = btrim(name) AND char_length(name) >= 1
  ),
  CONSTRAINT ck_subjects_color_hex CHECK (color_hex ~ '^#[0-9A-Fa-f]{6}$'),
  CONSTRAINT ck_subjects_category CHECK (
    category IN ('CORE', 'PRACTICAL', 'ELECTIVE', 'CO_CURRICULAR')
  ),
  CONSTRAINT ck_subjects_version_lock_non_neg CHECK (version_lock >= 0)
);

CREATE UNIQUE INDEX uq_subjects_code_per_school
  ON "${appSchema}".subjects (school_id, lower(code));

CREATE UNIQUE INDEX uq_subjects_name_per_school
  ON "${appSchema}".subjects (school_id, lower(name));

CREATE INDEX ix_subjects_school_active_name
  ON "${appSchema}".subjects (school_id, is_active, name, id);

-- 2. Subject Requirements (STANDARD defaults & complete CLASS_OVERRIDE rows)
CREATE TABLE "${appSchema}".subject_requirements (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  scope_type varchar(16) NOT NULL,
  standard_id uuid NOT NULL,
  class_section_id uuid NULL,
  subject_id uuid NOT NULL,
  weekly_periods smallint NOT NULL,
  single_periods smallint NOT NULL,
  double_blocks smallint NOT NULL,
  daily_max_periods smallint NULL,
  min_distinct_days smallint NULL,
  is_active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_subject_requirements PRIMARY KEY (id),
  CONSTRAINT fk_sr_standard
    FOREIGN KEY (school_id, academic_year_id, standard_id)
    REFERENCES "${appSchema}".standards (school_id, academic_year_id, id) ON DELETE RESTRICT,
  -- MATCH SIMPLE: NULL passes for STANDARD; non-NULL enforces matching school, year, AND standard!
  CONSTRAINT fk_sr_class_section
    FOREIGN KEY (school_id, academic_year_id, standard_id, class_section_id)
    REFERENCES "${appSchema}".class_sections (school_id, academic_year_id, standard_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_sr_subject
    FOREIGN KEY (school_id, subject_id)
    REFERENCES "${appSchema}".subjects (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT ck_sr_scope_type CHECK (scope_type IN ('STANDARD', 'CLASS_OVERRIDE')),
  CONSTRAINT ck_sr_scope_class_match CHECK (
    (scope_type = 'STANDARD' AND class_section_id IS NULL)
    OR (scope_type = 'CLASS_OVERRIDE' AND class_section_id IS NOT NULL)
  ),
  CONSTRAINT ck_sr_weekly_periods_range CHECK (weekly_periods >= 0 AND weekly_periods <= 168),
  CONSTRAINT ck_sr_standard_positive CHECK (scope_type = 'CLASS_OVERRIDE' OR weekly_periods >= 1),
  CONSTRAINT ck_sr_single_non_neg CHECK (single_periods >= 0),
  CONSTRAINT ck_sr_double_non_neg CHECK (double_blocks >= 0),
  CONSTRAINT ck_sr_block_sum_exact CHECK (weekly_periods = single_periods + (2 * double_blocks)),
  CONSTRAINT ck_sr_daily_max_range CHECK (
    daily_max_periods IS NULL OR (daily_max_periods >= 1 AND daily_max_periods <= 24)
  ),
  CONSTRAINT ck_sr_min_distinct_range CHECK (
    min_distinct_days IS NULL OR (min_distinct_days >= 1 AND min_distinct_days <= 7)
  ),
  CONSTRAINT ck_sr_version_lock_non_neg CHECK (version_lock >= 0)
);

-- Separate partial unique indexes close PostgreSQL NULL uniqueness loopholes
CREATE UNIQUE INDEX uq_sr_standard
  ON "${appSchema}".subject_requirements (school_id, academic_year_id, standard_id, subject_id)
  WHERE scope_type = 'STANDARD';

CREATE UNIQUE INDEX uq_sr_override
  ON "${appSchema}".subject_requirements (school_id, academic_year_id, standard_id, class_section_id, subject_id)
  WHERE scope_type = 'CLASS_OVERRIDE';

CREATE INDEX ix_sr_year_standard
  ON "${appSchema}".subject_requirements (school_id, academic_year_id, standard_id);

CREATE INDEX ix_sr_year_class
  ON "${appSchema}".subject_requirements (school_id, academic_year_id, class_section_id)
  WHERE class_section_id IS NOT NULL;

CREATE INDEX ix_sr_subject_ref
  ON "${appSchema}".subject_requirements (school_id, subject_id)
  WHERE is_active = true;

-- 3. Teacher Subject Eligibilities (scoped qualifications; NOT teaching assignments)
CREATE TABLE "${appSchema}".teacher_subject_eligibilities (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  teacher_id uuid NOT NULL,
  subject_id uuid NOT NULL,
  academic_year_id uuid NULL,
  standard_id uuid NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_teacher_subject_eligibilities PRIMARY KEY (id),
  CONSTRAINT fk_tse_teacher
    FOREIGN KEY (school_id, teacher_id)
    REFERENCES "${appSchema}".teachers (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_tse_subject
    FOREIGN KEY (school_id, subject_id)
    REFERENCES "${appSchema}".subjects (school_id, id) ON DELETE RESTRICT,
  -- MATCH SIMPLE: NULL pair = school-wide across all standards; non-NULL pair = exact year & standard
  CONSTRAINT fk_tse_standard
    FOREIGN KEY (school_id, academic_year_id, standard_id)
    REFERENCES "${appSchema}".standards (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT ck_tse_scope_pair CHECK (
    (academic_year_id IS NULL AND standard_id IS NULL)
    OR (academic_year_id IS NOT NULL AND standard_id IS NOT NULL)
  ),
  CONSTRAINT uq_tse_scope UNIQUE NULLS NOT DISTINCT (
    school_id, teacher_id, subject_id, academic_year_id, standard_id
  )
);

CREATE INDEX ix_tse_teacher_lookup
  ON "${appSchema}".teacher_subject_eligibilities (school_id, teacher_id);

CREATE INDEX ix_tse_subject_lookup
  ON "${appSchema}".teacher_subject_eligibilities (school_id, subject_id);

-- Explicit least-privilege grants (override V1 defaults explicitly)
REVOKE ALL ON TABLE "${appSchema}".subjects FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".subject_requirements FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".teacher_subject_eligibilities FROM PUBLIC, "${appRuntimeRole}";

GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".subjects TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".subject_requirements TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".teacher_subject_eligibilities TO "${appRuntimeRole}";
