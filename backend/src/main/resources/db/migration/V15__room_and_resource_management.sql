-- =============================================================================
-- Flyway V15: Optional Classroom, Laboratory and Resource Allocation
-- =============================================================================
-- Preserves V1-V14 strictly untouched. Room scheduling is strictly optional
-- (room_scheduling_enabled defaults to FALSE). Existing schools generate and
-- export timetables identically until they enable room scheduling.
-- =============================================================================

CREATE TABLE "${appSchema}".room_settings (
  school_id uuid NOT NULL,
  room_scheduling_enabled boolean NOT NULL DEFAULT false,
  home_room_bonus_weight smallint NOT NULL DEFAULT 25,
  minimize_room_changes_weight smallint NOT NULL DEFAULT 15,
  minimize_building_changes_weight smallint NOT NULL DEFAULT 20,
  preferred_subject_room_weight smallint NOT NULL DEFAULT 30,
  avoid_unnecessary_lab_weight smallint NOT NULL DEFAULT 20,
  version_lock bigint NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_room_settings PRIMARY KEY (school_id),
  CONSTRAINT fk_rs_school FOREIGN KEY (school_id)
    REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT ck_rs_weights CHECK (
    home_room_bonus_weight >= 0
    AND minimize_room_changes_weight >= 0
    AND minimize_building_changes_weight >= 0
    AND preferred_subject_room_weight >= 0
    AND avoid_unnecessary_lab_weight >= 0
  )
);

CREATE TABLE "${appSchema}".rooms (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  room_code varchar(32) NOT NULL,
  display_name varchar(120) NOT NULL,
  category varchar(36) NOT NULL DEFAULT 'REGULAR_CLASSROOM',
  custom_category_label varchar(64) NULL,
  building varchar(80) NOT NULL DEFAULT 'Main',
  floor_label varchar(32) NOT NULL DEFAULT 'Ground',
  capacity integer NOT NULL,
  equipment_tags jsonb NOT NULL DEFAULT '[]'::jsonb,
  active boolean NOT NULL DEFAULT true,
  notes varchar(500) NULL,
  version_lock bigint NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_rooms PRIMARY KEY (id),
  CONSTRAINT fk_rooms_school FOREIGN KEY (school_id)
    REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT uq_rooms_school_id UNIQUE (school_id, id),
  CONSTRAINT ck_rooms_code_nonempty CHECK (btrim(room_code) <> ''),
  CONSTRAINT ck_rooms_capacity CHECK (capacity > 0 AND capacity <= 5000),
  CONSTRAINT ck_rooms_category CHECK (category IN (
    'REGULAR_CLASSROOM', 'COMPUTER_LAB', 'SCIENCE_LAB', 'LIBRARY',
    'AUDITORIUM', 'SPORTS_GROUND', 'ART_MUSIC_ROOM', 'CUSTOM'
  ))
);

CREATE UNIQUE INDEX uq_rooms_school_code
  ON "${appSchema}".rooms (school_id, upper(btrim(room_code)));

CREATE INDEX ix_rooms_school_active_cat
  ON "${appSchema}".rooms (school_id, active, category);

CREATE TABLE "${appSchema}".room_availability_overrides (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  room_id uuid NOT NULL,
  time_slot_id uuid NOT NULL,
  availability_type varchar(20) NOT NULL DEFAULT 'UNAVAILABLE',
  reason varchar(200) NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_room_availability_overrides PRIMARY KEY (id),
  CONSTRAINT fk_rao_school FOREIGN KEY (school_id)
    REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT fk_rao_year FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_rao_room FOREIGN KEY (school_id, room_id)
    REFERENCES "${appSchema}".rooms (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_rao_slot FOREIGN KEY (school_id, academic_year_id, time_slot_id)
    REFERENCES "${appSchema}".time_slots (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT uq_rao_school_year_room_slot UNIQUE (school_id, academic_year_id, room_id, time_slot_id),
  CONSTRAINT ck_rao_type CHECK (availability_type IN ('UNAVAILABLE', 'PREFERRED'))
);

CREATE TABLE "${appSchema}".class_room_policies (
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  class_section_id uuid NOT NULL,
  student_strength integer NULL,
  home_room_id uuid NULL,
  permitted_room_ids jsonb NOT NULL DEFAULT '[]'::jsonb,
  version_lock bigint NOT NULL DEFAULT 0,
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_class_room_policies PRIMARY KEY (school_id, academic_year_id, class_section_id),
  CONSTRAINT fk_crp_school FOREIGN KEY (school_id)
    REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT fk_crp_class FOREIGN KEY (school_id, academic_year_id, class_section_id)
    REFERENCES "${appSchema}".class_sections (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_crp_home_room FOREIGN KEY (school_id, home_room_id)
    REFERENCES "${appSchema}".rooms (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT ck_crp_strength CHECK (student_strength IS NULL OR (student_strength > 0 AND student_strength <= 5000))
);

CREATE TABLE "${appSchema}".subject_room_requirements (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  subject_id uuid NOT NULL,
  standard_id uuid NULL,
  class_section_id uuid NULL,
  required_category varchar(36) NULL,
  required_equipment jsonb NOT NULL DEFAULT '[]'::jsonb,
  mandatory_room_id uuid NULL,
  preferred_room_id uuid NULL,
  room_free boolean NOT NULL DEFAULT false,
  share_across_standards boolean NOT NULL DEFAULT true,
  version_lock bigint NOT NULL DEFAULT 0,
  created_at timestamptz NOT NULL DEFAULT now(),
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_subject_room_requirements PRIMARY KEY (id),
  CONSTRAINT fk_srr_school FOREIGN KEY (school_id)
    REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT fk_srr_year FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_srr_subject FOREIGN KEY (school_id, subject_id)
    REFERENCES "${appSchema}".subjects (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_srr_standard FOREIGN KEY (school_id, academic_year_id, standard_id)
    REFERENCES "${appSchema}".standards (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_srr_class FOREIGN KEY (school_id, academic_year_id, class_section_id)
    REFERENCES "${appSchema}".class_sections (school_id, academic_year_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_srr_mandatory_room FOREIGN KEY (school_id, mandatory_room_id)
    REFERENCES "${appSchema}".rooms (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_srr_preferred_room FOREIGN KEY (school_id, preferred_room_id)
    REFERENCES "${appSchema}".rooms (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT ck_srr_category CHECK (required_category IS NULL OR required_category IN (
    'REGULAR_CLASSROOM', 'COMPUTER_LAB', 'SCIENCE_LAB', 'LIBRARY',
    'AUDITORIUM', 'SPORTS_GROUND', 'ART_MUSIC_ROOM', 'CUSTOM'
  )),
  CONSTRAINT ck_srr_free_exclusive CHECK (
    NOT room_free OR (required_category IS NULL AND mandatory_room_id IS NULL)
  )
);

CREATE INDEX ix_srr_school_year_subject
  ON "${appSchema}".subject_room_requirements (school_id, academic_year_id, subject_id);

CREATE TABLE "${appSchema}".locked_lesson_rooms (
  school_id uuid NOT NULL,
  academic_year_id uuid NOT NULL,
  lock_id uuid NOT NULL,
  room_id uuid NOT NULL,
  updated_at timestamptz NOT NULL DEFAULT now(),
  CONSTRAINT pk_locked_lesson_rooms PRIMARY KEY (school_id, academic_year_id, lock_id),
  CONSTRAINT fk_llr_school FOREIGN KEY (school_id)
    REFERENCES "${appSchema}".schools (id) ON DELETE RESTRICT,
  CONSTRAINT fk_llr_year FOREIGN KEY (school_id, academic_year_id)
    REFERENCES "${appSchema}".academic_years (school_id, id) ON DELETE RESTRICT,
  CONSTRAINT fk_llr_lock FOREIGN KEY (lock_id)
    REFERENCES "${appSchema}".locked_lessons (id) ON DELETE CASCADE,
  CONSTRAINT fk_llr_room FOREIGN KEY (school_id, room_id)
    REFERENCES "${appSchema}".rooms (school_id, id) ON DELETE RESTRICT
);

-- Least-privilege runtime grants (no DELETE on rooms/settings/policies; soft-deactivate rooms)
GRANT SELECT, INSERT, UPDATE ON "${appSchema}".room_settings TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE ON "${appSchema}".rooms TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON "${appSchema}".room_availability_overrides TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE ON "${appSchema}".class_room_policies TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON "${appSchema}".subject_room_requirements TO "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON "${appSchema}".locked_lesson_rooms TO "${appRuntimeRole}";
