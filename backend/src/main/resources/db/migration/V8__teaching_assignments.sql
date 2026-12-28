-- =============================================================================
-- iSM Timetables — V8 Teaching Assignments (V1.0 Single-Teacher Cardinality)
-- =============================================================================
-- Scope: Phase 14 only.
--   Creates:
--     - teaching_assignments (anchors teaching responsibility to stable
--       (school_id, academic_year_id, class_section_id, subject_id) identity —
--       NOT to replaceable subject_requirements rows!)
--
-- Design Decisions:
--   - V1.0 cardinality: ONE active teacher per (school, academic_year, class_section, subject).
--     Shared/split/co-teaching (FR-039) remains deferred; future expansion can add an
--     allocation/role column and replace uq_ta_active_class_subject via forward migration.
--   - Weekly demand is NEVER duplicated on teaching_assignments — it is derived
--     authoritatively from EffectiveCurriculumResolver so curriculum edits never drift
--     against a stale duplicate allocated_weekly_periods column.
--   - Tenant-aware composite foreign keys use ON DELETE RESTRICT so historical or
--     active references cannot silently break across schools, years, classes, subjects,
--     or teachers.
--   - Runtime role receives SELECT, INSERT, UPDATE, DELETE strictly so removing a
--     teaching assignment prior to Phase 15 scheduling works cleanly (incarnation-scoped
--     ETags "ta-{id}-v{version_lock}" prevent stale ETags from matching recreated rows).
--   - Defers: scheduling_rule_profiles, subject_slot_preferences, locked_lessons (Phase 14.1),
--     and generated timetables (Phase 15).
-- =============================================================================

CREATE TABLE "${appSchema}".teaching_assignments (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  class_section_id uuid NOT NULL,
  subject_id uuid NOT NULL,
  teacher_id uuid NOT NULL,
  is_active boolean NOT NULL DEFAULT true,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  version_lock bigint NOT NULL DEFAULT 0,
  CONSTRAINT pk_teaching_assignments PRIMARY KEY (id),
  CONSTRAINT fk_ta_year
    FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_ta_class_section
    FOREIGN KEY (school_id, academic_year_id, class_section_id)
    REFERENCES "${appSchema}".class_sections (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_ta_subject
    FOREIGN KEY (school_id, subject_id)
    REFERENCES "${appSchema}".subjects (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_ta_teacher
    FOREIGN KEY (school_id, teacher_id)
    REFERENCES "${appSchema}".teachers (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT uq_ta_school_year_id UNIQUE (school_id, academic_year_id, id),
  CONSTRAINT ck_ta_version_lock_non_neg CHECK (version_lock >= 0)
);

-- Single active teacher per effective class-subject identity (V1.0 cardinality; FR-039 deferred)
CREATE UNIQUE INDEX uq_ta_active_class_subject
  ON "${appSchema}".teaching_assignments (school_id, academic_year_id, class_section_id, subject_id)
  WHERE is_active = true;

-- Lookup indexes for teacher workload reconciliation, class matrices & subject filters
CREATE INDEX ix_ta_year_teacher_active
  ON "${appSchema}".teaching_assignments (school_id, academic_year_id, teacher_id)
  WHERE is_active = true;

CREATE INDEX ix_ta_year_class_active
  ON "${appSchema}".teaching_assignments (school_id, academic_year_id, class_section_id)
  WHERE is_active = true;

CREATE INDEX ix_ta_year_subject_active
  ON "${appSchema}".teaching_assignments (school_id, academic_year_id, subject_id)
  WHERE is_active = true;

-- Explicit least-privilege grants (override V1 defaults explicitly)
REVOKE ALL ON TABLE "${appSchema}".teaching_assignments FROM PUBLIC, "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".teaching_assignments TO "${appRuntimeRole}";
