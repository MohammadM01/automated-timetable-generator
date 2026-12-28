-- =============================================================================
-- iSM Timetables — V9 Scheduling Rule Profiles, Subject Slot Preferences & Locked Lessons
-- =============================================================================
-- Scope: Phase 14.1 only (final configuration schema before Phase 15 solver).
--   Creates:
--     - scheduling_rule_profiles (typed bounded integer weights for active V1.0 soft
--       constraints CON-S01..S07 and CON-S09; CON-S08 & CON-S10 explicitly deferred)
--     - subject_slot_preferences (FR-028; sparse PREFERRED / AVOIDED / PROHIBITED
--       entries anchored to stable (standard|class_section, subject, time_slot) identities)
--     - locked_lessons (CON-H17; anchored to stable teaching_assignments identity)
--     - locked_lesson_slots (explicit per-slot occupancy table guaranteeing DB-enforced
--       class and teacher collision prevention across single & double blocks!)
--   Extends:
--     - standards.subject_pref_revision (composite ETag dependency)
--     - class_sections.subject_pref_revision (composite ETag dependency)
--     - teaching_assignments uq_ta_consistency (composite FK anchor for locked_lessons)
--
-- Notes:
--   - Hard constraints can NEVER be disabled or converted to soft preferences here.
--   - No arbitrary JSON rule blobs, expressions, or user SQL accepted.
--   - Double-block slot #2 collisions are rejected directly by PostgreSQL UNIQUE
--     constraints on locked_lesson_slots (uq_lls_class_slot, uq_lls_teacher_slot).
--   - locked_lesson_slots cascades strictly on locked_lessons delete (unlock);
--     all calendar/assignment/teacher/class/subject FKs use ON DELETE RESTRICT.
-- =============================================================================

-- Revision counters for composite subject-preference ETags
ALTER TABLE "${appSchema}".standards
  ADD COLUMN subject_pref_revision bigint NOT NULL DEFAULT 0,
  ADD CONSTRAINT ck_standards_subj_pref_rev_non_neg CHECK (subject_pref_revision >= 0);

ALTER TABLE "${appSchema}".class_sections
  ADD COLUMN subject_pref_revision bigint NOT NULL DEFAULT 0,
  ADD CONSTRAINT ck_cs_subj_pref_rev_non_neg CHECK (subject_pref_revision >= 0);

-- Composite parent-consistency anchor on teaching_assignments so locked_lessons
-- cannot reference a mismatched class_section_id or teacher_id in PostgreSQL!
ALTER TABLE "${appSchema}".teaching_assignments
  ADD CONSTRAINT uq_ta_consistency UNIQUE (school_id, academic_year_id, id, class_section_id, teacher_id);

-- 1. Scheduling Rule Profiles (typed integer weights; V1.0 active soft constraints only)
CREATE TABLE "${appSchema}".scheduling_rule_profiles (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  name varchar(80) NOT NULL,
  is_default boolean NOT NULL DEFAULT true,
  w_balanced_daily_load integer NOT NULL DEFAULT 10,
  w_minimize_teacher_gaps integer NOT NULL DEFAULT 15,
  w_subject_distribution integer NOT NULL DEFAULT 10,
  w_preferred_morning_subjects integer NOT NULL DEFAULT 5,
  w_avoid_late_subjects integer NOT NULL DEFAULT 5,
  w_preferred_teacher_periods integer NOT NULL DEFAULT 8,
  w_balanced_free_spread integer NOT NULL DEFAULT 5,
  w_avoid_adjacent_singles integer NOT NULL DEFAULT 12,
  profile_version integer NOT NULL DEFAULT 1,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_scheduling_rule_profiles PRIMARY KEY (id),
  CONSTRAINT fk_srp_year
    FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT ck_srp_name_non_blank CHECK (name = btrim(name) AND char_length(name) >= 2),
  CONSTRAINT ck_srp_w_s01 CHECK (w_balanced_daily_load BETWEEN 0 AND 1000),
  CONSTRAINT ck_srp_w_s02 CHECK (w_minimize_teacher_gaps BETWEEN 0 AND 1000),
  CONSTRAINT ck_srp_w_s03 CHECK (w_subject_distribution BETWEEN 0 AND 1000),
  CONSTRAINT ck_srp_w_s04 CHECK (w_preferred_morning_subjects BETWEEN 0 AND 1000),
  CONSTRAINT ck_srp_w_s05 CHECK (w_avoid_late_subjects BETWEEN 0 AND 1000),
  CONSTRAINT ck_srp_w_s06 CHECK (w_preferred_teacher_periods BETWEEN 0 AND 1000),
  CONSTRAINT ck_srp_w_s07 CHECK (w_balanced_free_spread BETWEEN 0 AND 1000),
  CONSTRAINT ck_srp_w_s09 CHECK (w_avoid_adjacent_singles BETWEEN 0 AND 1000),
  CONSTRAINT ck_srp_profile_version_pos CHECK (profile_version >= 1),
  CONSTRAINT ck_srp_version_lock_non_neg CHECK (version_lock >= 0)
);

CREATE UNIQUE INDEX uq_srp_one_default_per_year
  ON "${appSchema}".scheduling_rule_profiles (school_id, academic_year_id)
  WHERE is_default = true;

CREATE UNIQUE INDEX uq_srp_name_per_year
  ON "${appSchema}".scheduling_rule_profiles (school_id, academic_year_id, lower(name));

-- 2. Subject Slot Preferences (FR-028; sparse, scoped STANDARD or CLASS_OVERRIDE)
CREATE TABLE "${appSchema}".subject_slot_preferences (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  scope_type varchar(16) NOT NULL,
  standard_id uuid NOT NULL,
  class_section_id uuid NULL,
  subject_id uuid NOT NULL,
  time_slot_id uuid NOT NULL,
  preference_type varchar(16) NOT NULL,
  reason varchar(120) NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_subject_slot_preferences PRIMARY KEY (id),
  CONSTRAINT fk_ssp_standard
    FOREIGN KEY (school_id, academic_year_id, standard_id)
    REFERENCES "${appSchema}".standards (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_ssp_class_section
    FOREIGN KEY (school_id, academic_year_id, standard_id, class_section_id)
    REFERENCES "${appSchema}".class_sections (school_id, academic_year_id, standard_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_ssp_subject
    FOREIGN KEY (school_id, subject_id)
    REFERENCES "${appSchema}".subjects (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_ssp_time_slot
    FOREIGN KEY (school_id, academic_year_id, time_slot_id)
    REFERENCES "${appSchema}".time_slots (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT ck_ssp_scope_type CHECK (scope_type IN ('STANDARD', 'CLASS_OVERRIDE')),
  CONSTRAINT ck_ssp_scope_class_match CHECK (
    (scope_type = 'STANDARD' AND class_section_id IS NULL)
    OR (scope_type = 'CLASS_OVERRIDE' AND class_section_id IS NOT NULL)
  ),
  CONSTRAINT ck_ssp_pref_type CHECK (preference_type IN ('PREFERRED', 'AVOIDED', 'PROHIBITED')),
  CONSTRAINT ck_ssp_reason_non_blank CHECK (reason IS NULL OR char_length(btrim(reason)) >= 1)
);

CREATE UNIQUE INDEX uq_ssp_standard
  ON "${appSchema}".subject_slot_preferences (school_id, academic_year_id, standard_id, subject_id, time_slot_id)
  WHERE scope_type = 'STANDARD';

CREATE UNIQUE INDEX uq_ssp_override
  ON "${appSchema}".subject_slot_preferences (school_id, academic_year_id, standard_id, class_section_id, subject_id, time_slot_id)
  WHERE scope_type = 'CLASS_OVERRIDE';

CREATE INDEX ix_ssp_year_slot
  ON "${appSchema}".subject_slot_preferences (school_id, academic_year_id, time_slot_id);

-- 3. Locked Lessons (CON-H17; V1.0 supports duration 1 or 2; triple blocks FR-027 deferred)
CREATE TABLE "${appSchema}".locked_lessons (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  teaching_assignment_id uuid NOT NULL,
  class_section_id uuid NOT NULL,
  teacher_id uuid NOT NULL,
  start_time_slot_id uuid NOT NULL,
  duration_periods smallint NOT NULL,
  lock_reason varchar(120) NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_locked_lessons PRIMARY KEY (id),
  CONSTRAINT fk_ll_assignment_consistency
    FOREIGN KEY (school_id, academic_year_id, teaching_assignment_id, class_section_id, teacher_id)
    REFERENCES "${appSchema}".teaching_assignments (school_id, academic_year_id, id, class_section_id, teacher_id)
    ON DELETE RESTRICT,
  CONSTRAINT fk_ll_start_slot
    FOREIGN KEY (school_id, academic_year_id, start_time_slot_id)
    REFERENCES "${appSchema}".time_slots (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT uq_ll_parent_consistency UNIQUE (school_id, academic_year_id, id, class_section_id, teacher_id),
  CONSTRAINT ck_ll_duration CHECK (duration_periods IN (1, 2)),
  CONSTRAINT ck_ll_reason_non_blank CHECK (lock_reason IS NULL OR char_length(btrim(lock_reason)) >= 1),
  CONSTRAINT ck_ll_version_lock_non_neg CHECK (version_lock >= 0)
);

CREATE INDEX ix_ll_year_assignment
  ON "${appSchema}".locked_lessons (school_id, academic_year_id, teaching_assignment_id);

-- 4. Locked Lesson Slots (explicit per-slot occupancy enforcing double-block collision safety!)
CREATE TABLE "${appSchema}".locked_lesson_slots (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  locked_lesson_id uuid NOT NULL,
  slot_offset smallint NOT NULL,
  time_slot_id uuid NOT NULL,
  class_section_id uuid NOT NULL,
  teacher_id uuid NOT NULL,
  CONSTRAINT pk_locked_lesson_slots PRIMARY KEY (id),
  CONSTRAINT fk_lls_parent
    FOREIGN KEY (school_id, academic_year_id, locked_lesson_id, class_section_id, teacher_id)
    REFERENCES "${appSchema}".locked_lessons (school_id, academic_year_id, id, class_section_id, teacher_id)
    ON DELETE CASCADE,
  CONSTRAINT fk_lls_time_slot
    FOREIGN KEY (school_id, academic_year_id, time_slot_id)
    REFERENCES "${appSchema}".time_slots (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT ck_lls_offset CHECK (slot_offset IN (0, 1)),
  CONSTRAINT uq_lls_lesson_offset UNIQUE (locked_lesson_id, slot_offset),
  CONSTRAINT uq_lls_class_slot UNIQUE (school_id, academic_year_id, class_section_id, time_slot_id),
  CONSTRAINT uq_lls_teacher_slot UNIQUE (school_id, academic_year_id, teacher_id, time_slot_id)
);

CREATE INDEX ix_lls_year_slot
  ON "${appSchema}".locked_lesson_slots (school_id, academic_year_id, time_slot_id);

-- Explicit least-privilege grants
REVOKE ALL ON TABLE "${appSchema}".scheduling_rule_profiles FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".subject_slot_preferences FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".locked_lessons FROM PUBLIC, "${appRuntimeRole}";
REVOKE ALL ON TABLE "${appSchema}".locked_lesson_slots FROM PUBLIC, "${appRuntimeRole}";

GRANT SELECT, INSERT, UPDATE ON TABLE "${appSchema}".scheduling_rule_profiles TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".subject_slot_preferences TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".locked_lessons TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".locked_lesson_slots TO "${appRuntimeRole}";
