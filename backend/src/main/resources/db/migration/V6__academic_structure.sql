-- =============================================================================
-- iSM Timetables — V6 Academic Structure, Standards, Class Sections & Class Availability
-- =============================================================================
-- Scope: Phase 12 only.
--   Creates:
--     - standards (dynamic grade levels per school & academic year; soft-deactivated)
--     - class_sections (divisions belonging to a standard; derived display label NOT stored)
--     - class_slot_unavailabilities (sparse slot OR durable whole-day XOR restrictions)
--   Defers: subjects, subject_requirements, teacher_subject_eligibilities, teaching_assignments.
--
-- Notes:
--   - Standard name & division label are stored separately; API derives displayLabel
--     ("V G1") dynamically so renaming a standard updates every class label immediately.
--   - Whole-day unavailability stores working_day_layout_id with time_slot_id NULL
--     so newly added teaching slots on that day automatically inherit the restriction.
--   - Composite FKs use ON DELETE RESTRICT so calendar edits never silently drop restrictions.
--   - Runtime role gets NO physical DELETE on standards or class_sections (soft deactivate).
-- =============================================================================

-- 1. Standards (soft-deactivated; never hard-deleted by runtime)
CREATE TABLE "${appSchema}".standards (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  code varchar(20) NOT NULL,
  name varchar(60) NOT NULL,
  sort_order integer NOT NULL,
  is_active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_standards PRIMARY KEY (id),
  CONSTRAINT fk_standards_year
    FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT uq_standards_school_year_id UNIQUE (school_id, academic_year_id, id),
  CONSTRAINT ck_standards_code_normalized CHECK (
    code = upper(btrim(code)) AND char_length(code) >= 1
  ),
  CONSTRAINT ck_standards_name_non_blank CHECK (
    name = btrim(name) AND char_length(name) >= 1
  ),
  CONSTRAINT ck_standards_sort_order_pos CHECK (sort_order >= 1),
  CONSTRAINT ck_standards_version_lock_non_neg CHECK (version_lock >= 0)
);

CREATE UNIQUE INDEX uq_standards_code_per_year
  ON "${appSchema}".standards (school_id, academic_year_id, lower(code));

CREATE UNIQUE INDEX uq_standards_name_per_year
  ON "${appSchema}".standards (school_id, academic_year_id, lower(name));

CREATE INDEX ix_standards_year_order
  ON "${appSchema}".standards (school_id, academic_year_id, sort_order, id);

-- 2. Class Sections / Divisions (soft-deactivated; never hard-deleted by runtime)
CREATE TABLE "${appSchema}".class_sections (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  standard_id uuid NOT NULL,
  division_label varchar(20) NOT NULL,
  sort_order integer NOT NULL DEFAULT 1,
  student_capacity smallint NULL,
  homeroom_label varchar(40) NULL,
  class_teacher_id uuid NULL,
  is_active boolean NOT NULL DEFAULT true,
  availability_revision bigint NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_class_sections PRIMARY KEY (id),
  CONSTRAINT fk_class_sections_standard
    FOREIGN KEY (school_id, academic_year_id, standard_id)
    REFERENCES "${appSchema}".standards (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_class_sections_teacher
    FOREIGN KEY (school_id, class_teacher_id)
    REFERENCES "${appSchema}".teachers (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT uq_class_sections_school_year_id UNIQUE (school_id, academic_year_id, id),
  CONSTRAINT uq_class_sections_school_year_std_id UNIQUE (school_id, academic_year_id, standard_id, id),
  CONSTRAINT ck_cs_division_label_non_blank CHECK (
    division_label = btrim(division_label) AND char_length(division_label) >= 1
  ),
  CONSTRAINT ck_cs_sort_order_pos CHECK (sort_order >= 1),
  CONSTRAINT ck_cs_student_capacity_pos CHECK (student_capacity IS NULL OR student_capacity >= 1),
  CONSTRAINT ck_cs_homeroom_non_blank CHECK (homeroom_label IS NULL OR char_length(btrim(homeroom_label)) >= 1),
  CONSTRAINT ck_cs_avail_rev_non_neg CHECK (availability_revision >= 0),
  CONSTRAINT ck_cs_version_lock_non_neg CHECK (version_lock >= 0)
);

CREATE UNIQUE INDEX uq_cs_division_per_standard
  ON "${appSchema}".class_sections (school_id, academic_year_id, standard_id, lower(division_label));

CREATE INDEX ix_cs_year_standard_order
  ON "${appSchema}".class_sections (school_id, academic_year_id, standard_id, sort_order, id);

CREATE INDEX ix_cs_teacher_ref
  ON "${appSchema}".class_sections (school_id, class_teacher_id)
  WHERE class_teacher_id IS NOT NULL;

-- 3. Sparse Class Unavailability (slot-level OR whole-day XOR)
CREATE TABLE "${appSchema}".class_slot_unavailabilities (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  class_section_id uuid NOT NULL,
  time_slot_id uuid NULL,
  working_day_layout_id uuid NULL,
  reason varchar(120) NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_class_slot_unavailabilities PRIMARY KEY (id),
  CONSTRAINT fk_csu_class_section
    FOREIGN KEY (school_id, academic_year_id, class_section_id)
    REFERENCES "${appSchema}".class_sections (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_csu_time_slot
    FOREIGN KEY (school_id, academic_year_id, time_slot_id)
    REFERENCES "${appSchema}".time_slots (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_csu_working_day
    FOREIGN KEY (school_id, academic_year_id, working_day_layout_id)
    REFERENCES "${appSchema}".working_day_layouts (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT ck_csu_target_xor CHECK (
    (time_slot_id IS NOT NULL AND working_day_layout_id IS NULL)
    OR (time_slot_id IS NULL AND working_day_layout_id IS NOT NULL)
  )
);

CREATE UNIQUE INDEX uq_csu_class_slot
  ON "${appSchema}".class_slot_unavailabilities (school_id, academic_year_id, class_section_id, time_slot_id)
  WHERE time_slot_id IS NOT NULL;

CREATE UNIQUE INDEX uq_csu_class_day
  ON "${appSchema}".class_slot_unavailabilities (school_id, academic_year_id, class_section_id, working_day_layout_id)
  WHERE working_day_layout_id IS NOT NULL;

CREATE INDEX ix_csu_lookup
  ON "${appSchema}".class_slot_unavailabilities (school_id, academic_year_id, class_section_id);

CREATE INDEX ix_csu_slot_ref
  ON "${appSchema}".class_slot_unavailabilities (school_id, academic_year_id, time_slot_id)
  WHERE time_slot_id IS NOT NULL;

CREATE INDEX ix_csu_day_ref
  ON "${appSchema}".class_slot_unavailabilities (school_id, academic_year_id, working_day_layout_id)
  WHERE working_day_layout_id IS NOT NULL;

-- Explicit least-privilege grants (override V1 defaults explicitly)
REVOKE ALL ON TABLE "${appSchema}".standards FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".class_sections FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".class_slot_unavailabilities FROM PUBLIC, "${appRuntimeRole}";

GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".standards TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".class_sections TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".class_slot_unavailabilities TO "${appRuntimeRole}";
