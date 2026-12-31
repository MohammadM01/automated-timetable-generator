-- =============================================================================
-- iSM Timetables — V16 Data Management, Controlled Deletion & School Reset
-- =============================================================================
-- Security & Integrity Design (Phase F15.3 / ADR-0019):
--   1. Adds schools.data_reset_epoch to fence stale background/request-bound
--      workers and client tabs across full school resets.
--   2. Adds data_management_confirmations for short-lived, single-use,
--      server-bound preview tokens (no password or deleted PII stored).
--   3. Preserves strict least-privilege grants for runtime role:
--      - audit_events stays strictly append-only (SELECT, INSERT only).
--      - users, schools, school_memberships stay NO-DELETE for runtime role.
--      - timetable_versions, timetable_revisions, generation_job_alternatives
--        stay NO-DELETE for runtime role; deletion happens exclusively inside
--        SECURITY DEFINER controlled purge functions scoped by p_school_id.
--   4. Updates fn_protect_immutable_timetable_version() so PUBLISHED /
--      SUPERSEDED rows remain immutable unless transaction-local setting
--      ism.allow_controlled_timetable_delete = 'on' is set inside a controlled
--      SECURITY DEFINER purge function.
--   5. Zero TRUNCATE, zero DROP, zero disabled foreign keys.
-- =============================================================================

-- 1. Reset epoch column on schools for stale-worker & cross-tab fencing
ALTER TABLE "${appSchema}".schools
  ADD COLUMN IF NOT EXISTS data_reset_epoch bigint NOT NULL DEFAULT 0,
  ADD CONSTRAINT ck_schools_reset_epoch_non_neg CHECK (data_reset_epoch >= 0);

-- 2. Short-lived single-use server-side confirmation tokens for destructive resets
CREATE TABLE "${appSchema}".data_management_confirmations (
  id uuid NOT NULL,
  school_id uuid NOT NULL,
  actor_user_id uuid NOT NULL,
  action_type varchar(32) NOT NULL,
  target_academic_year_id uuid NULL,
  include_published boolean NOT NULL DEFAULT false,
  remove_academic_year boolean NOT NULL DEFAULT false,
  expected_config_revision bigint NOT NULL,
  expected_reset_epoch bigint NOT NULL,
  preview_counts_json jsonb NOT NULL DEFAULT '{}'::jsonb,
  idempotency_key varchar(128) NULL,
  created_at timestamptz NOT NULL DEFAULT now(),
  expires_at timestamptz NOT NULL,
  consumed_at timestamptz NULL,
  result_summary_json jsonb NULL,
  CONSTRAINT pk_dm_confirmations PRIMARY KEY (id),
  CONSTRAINT fk_dm_conf_school
    FOREIGN KEY (school_id) REFERENCES "${appSchema}".schools (id) ON DELETE CASCADE,
  CONSTRAINT ck_dm_conf_action
    CHECK (action_type IN ('TIMETABLES_RESET', 'ACADEMIC_YEAR_RESET', 'FULL_SCHOOL_RESET', 'ACCOUNT_DELETION')),
  CONSTRAINT ck_dm_conf_year_scope
    CHECK (
      (action_type = 'ACADEMIC_YEAR_RESET' AND target_academic_year_id IS NOT NULL)
      OR (action_type <> 'ACADEMIC_YEAR_RESET')
    ),
  CONSTRAINT ck_dm_conf_expiry CHECK (expires_at > created_at)
);

CREATE INDEX ix_dm_conf_school_actor
  ON "${appSchema}".data_management_confirmations (school_id, actor_user_id, created_at DESC);

CREATE UNIQUE INDEX uq_dm_conf_school_idem
  ON "${appSchema}".data_management_confirmations (school_id, idempotency_key)
  WHERE idempotency_key IS NOT NULL;

REVOKE ALL ON TABLE "${appSchema}".data_management_confirmations FROM PUBLIC, "${appRuntimeRole}";
GRANT SELECT, INSERT, UPDATE, DELETE ON TABLE "${appSchema}".data_management_confirmations TO "${appRuntimeRole}";

-- 3. ZERO direct DELETE grants added on core operational/identity/audit/historical tables.
--    Also explicitly revoke the accidental V1 default DELETE privilege left on V15
--    room_settings, rooms, and class_room_policies (V15 omitted REVOKE ALL).
--    Runtime role keeps SQLSTATE 42501 (no direct DELETE) on teachers, standards,
--    class_sections, subjects, rooms, room_settings, class_room_policies, academic_years,
--    scheduling_rule_profiles, teacher_workload_policies, teacher_absences,
--    substitution_policies, import_batches, timetable_versions, timetable_revisions,
--    generation_jobs, generation_job_alternatives, users, schools, school_memberships,
--    and audit_events.
--    All permanent deletions pass strictly through school-scoped SECURITY DEFINER functions below.
REVOKE DELETE ON TABLE "${appSchema}".room_settings FROM PUBLIC, "${appRuntimeRole}";
REVOKE DELETE ON TABLE "${appSchema}".rooms FROM PUBLIC, "${appRuntimeRole}";
REVOKE DELETE ON TABLE "${appSchema}".class_room_policies FROM PUBLIC, "${appRuntimeRole}";

-- 4. Update immutable timetable trigger to permit deletion ONLY inside controlled purge
CREATE OR REPLACE FUNCTION "${appSchema}".fn_protect_immutable_timetable_version()
RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    IF OLD.status IN ('PUBLISHED', 'SUPERSEDED') THEN
      IF current_setting('ism.allow_controlled_timetable_delete', true) = 'on' THEN
        RETURN OLD;
      END IF;
      RAISE EXCEPTION 'Cannot delete immutable published/superseded timetable version %', OLD.id;
    END IF;
    RETURN OLD;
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

-- 5. Helper: delete a single DRAFT timetable version and its revisions (never PUBLISHED/SUPERSEDED)
CREATE OR REPLACE FUNCTION "${appSchema}".fn_delete_timetable_draft(
  p_school_id uuid,
  p_version_id uuid
)
RETURNS integer LANGUAGE plpgsql SECURITY DEFINER SET search_path = "${appSchema}", pg_catalog AS $$
DECLARE
  v_status varchar(20);
  v_deleted integer := 0;
BEGIN
  PERFORM 1 FROM schools WHERE id = p_school_id FOR NO KEY UPDATE;
  SELECT status INTO v_status FROM timetable_versions WHERE school_id = p_school_id AND id = p_version_id;
  IF NOT FOUND THEN
    RETURN 0;
  END IF;
  IF v_status <> 'DRAFT' THEN
    RAISE EXCEPTION 'CANNOT_DELETE_IMMUTABLE_TIMETABLE' USING ERRCODE = '23514';
  END IF;
  DELETE FROM timetable_revisions WHERE school_id = p_school_id AND timetable_version_id = p_version_id;
  DELETE FROM timetable_versions WHERE school_id = p_school_id AND id = p_version_id AND status = 'DRAFT';
  GET DIAGNOSTICS v_deleted = ROW_COUNT;
  RETURN v_deleted;
END;
$$;

-- 6. Helper: delete a single non-active generation job and its alternatives
CREATE OR REPLACE FUNCTION "${appSchema}".fn_delete_generation_job(
  p_school_id uuid,
  p_job_id uuid
)
RETURNS integer LANGUAGE plpgsql SECURITY DEFINER SET search_path = "${appSchema}", pg_catalog AS $$
DECLARE
  v_status varchar(24);
  v_deleted integer := 0;
BEGIN
  PERFORM 1 FROM schools WHERE id = p_school_id FOR NO KEY UPDATE;
  SELECT status INTO v_status FROM generation_jobs WHERE school_id = p_school_id AND id = p_job_id;
  IF NOT FOUND THEN
    RETURN 0;
  END IF;
  IF v_status IN ('QUEUED', 'RUNNING') THEN
    RAISE EXCEPTION 'ACTIVE_GENERATION_JOB' USING ERRCODE = '55P03';
  END IF;
  DELETE FROM generation_job_alternatives WHERE school_id = p_school_id AND job_id = p_job_id;
  DELETE FROM generation_jobs WHERE school_id = p_school_id AND id = p_job_id;
  GET DIAGNOSTICS v_deleted = ROW_COUNT;
  RETURN v_deleted;
END;
$$;

-- 7. Helper: delete a single unconfirmed/cancelled substitution plan and its assignments
CREATE OR REPLACE FUNCTION "${appSchema}".fn_delete_substitution_plan(
  p_school_id uuid,
  p_plan_id uuid
)
RETURNS integer LANGUAGE plpgsql SECURITY DEFINER SET search_path = "${appSchema}", pg_catalog AS $$
DECLARE
  v_deleted integer := 0;
BEGIN
  PERFORM 1 FROM schools WHERE id = p_school_id FOR NO KEY UPDATE;
  IF NOT EXISTS (SELECT 1 FROM substitution_plans WHERE school_id = p_school_id AND id = p_plan_id) THEN
    RETURN 0;
  END IF;
  DELETE FROM substitution_assignments WHERE school_id = p_school_id AND plan_id = p_plan_id;
  DELETE FROM substitution_plans WHERE school_id = p_school_id AND id = p_plan_id;
  GET DIAGNOSTICS v_deleted = ROW_COUNT;
  RETURN v_deleted;
END;
$$;

-- 7b. Controlled single-record deletion helpers (strictly school-scoped, zero direct runtime DELETE grants)
CREATE OR REPLACE FUNCTION "${appSchema}".fn_delete_teacher_safe(
  p_school_id uuid,
  p_teacher_id uuid,
  p_cascade boolean,
  p_clear_class_teacher boolean
)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path = "${appSchema}", pg_catalog AS $$
DECLARE
  c_locks integer := 0; c_assigns integer := 0; c_absences integer := 0;
  c_ct integer := 0; c_elig integer := 0; c_prefs integer := 0; c_wl integer := 0; c_del integer := 0;
BEGIN
  PERFORM 1 FROM schools WHERE id = p_school_id FOR NO KEY UPDATE;
  IF NOT EXISTS (SELECT 1 FROM teachers WHERE school_id = p_school_id AND id = p_teacher_id) THEN
    RAISE EXCEPTION 'NOT_FOUND' USING ERRCODE = 'P0002';
  END IF;
  SELECT count(*) INTO c_assigns FROM teaching_assignments WHERE school_id = p_school_id AND teacher_id = p_teacher_id;
  SELECT count(*) INTO c_absences FROM teacher_absences WHERE school_id = p_school_id AND teacher_id = p_teacher_id;
  IF NOT p_cascade AND (c_assigns > 0 OR c_absences > 0) THEN
    RAISE EXCEPTION 'TEACHER_HAS_DEPENDENCIES' USING ERRCODE = '23514';
  END IF;
  DELETE FROM locked_lessons WHERE school_id = p_school_id AND teacher_id = p_teacher_id; GET DIAGNOSTICS c_locks = ROW_COUNT;
  DELETE FROM teaching_assignments WHERE school_id = p_school_id AND teacher_id = p_teacher_id; GET DIAGNOSTICS c_assigns = ROW_COUNT;
  DELETE FROM teacher_absences WHERE school_id = p_school_id AND teacher_id = p_teacher_id; GET DIAGNOSTICS c_absences = ROW_COUNT;
  IF p_clear_class_teacher THEN
    UPDATE class_sections SET class_teacher_id = NULL, updated_at = now() WHERE school_id = p_school_id AND class_teacher_id = p_teacher_id;
    GET DIAGNOSTICS c_ct = ROW_COUNT;
  END IF;
  DELETE FROM teacher_subject_eligibilities WHERE school_id = p_school_id AND teacher_id = p_teacher_id; GET DIAGNOSTICS c_elig = ROW_COUNT;
  DELETE FROM teacher_slot_preferences WHERE school_id = p_school_id AND teacher_id = p_teacher_id; GET DIAGNOSTICS c_prefs = ROW_COUNT;
  DELETE FROM teacher_workload_policies WHERE school_id = p_school_id AND teacher_id = p_teacher_id; GET DIAGNOSTICS c_wl = ROW_COUNT;
  DELETE FROM teachers WHERE school_id = p_school_id AND id = p_teacher_id; GET DIAGNOSTICS c_del = ROW_COUNT;
  UPDATE schools SET scheduling_config_revision = scheduling_config_revision + 1, version_lock = version_lock + 1, updated_at = now() WHERE id = p_school_id;
  RETURN jsonb_build_object('deleted', c_del, 'locked_lessons', c_locks, 'teaching_assignments', c_assigns, 'teacher_absences', c_absences,
    'class_teacher_links_cleared', c_ct, 'teacher_subject_eligibilities', c_elig, 'teacher_slot_preferences', c_prefs, 'teacher_workload_policies', c_wl);
END;
$$;

CREATE OR REPLACE FUNCTION "${appSchema}".fn_delete_class_section_safe(
  p_school_id uuid,
  p_class_section_id uuid,
  p_cascade boolean
)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path = "${appSchema}", pg_catalog AS $$
DECLARE
  c_locks integer := 0; c_assigns integer := 0; c_srr integer := 0; c_crp integer := 0;
  c_sp integer := 0; c_sr integer := 0; c_cu integer := 0; c_del integer := 0;
BEGIN
  PERFORM 1 FROM schools WHERE id = p_school_id FOR NO KEY UPDATE;
  IF NOT EXISTS (SELECT 1 FROM class_sections WHERE school_id = p_school_id AND id = p_class_section_id) THEN
    RAISE EXCEPTION 'NOT_FOUND' USING ERRCODE = 'P0002';
  END IF;
  SELECT count(*) INTO c_assigns FROM teaching_assignments WHERE school_id = p_school_id AND class_section_id = p_class_section_id;
  IF NOT p_cascade AND c_assigns > 0 THEN
    RAISE EXCEPTION 'CLASS_HAS_DEPENDENCIES' USING ERRCODE = '23514';
  END IF;
  DELETE FROM locked_lessons WHERE school_id = p_school_id AND class_section_id = p_class_section_id; GET DIAGNOSTICS c_locks = ROW_COUNT;
  DELETE FROM teaching_assignments WHERE school_id = p_school_id AND class_section_id = p_class_section_id; GET DIAGNOSTICS c_assigns = ROW_COUNT;
  DELETE FROM subject_room_requirements WHERE school_id = p_school_id AND class_section_id = p_class_section_id; GET DIAGNOSTICS c_srr = ROW_COUNT;
  DELETE FROM class_room_policies WHERE school_id = p_school_id AND class_section_id = p_class_section_id; GET DIAGNOSTICS c_crp = ROW_COUNT;
  DELETE FROM subject_slot_preferences WHERE school_id = p_school_id AND class_section_id = p_class_section_id; GET DIAGNOSTICS c_sp = ROW_COUNT;
  DELETE FROM subject_requirements WHERE school_id = p_school_id AND class_section_id = p_class_section_id; GET DIAGNOSTICS c_sr = ROW_COUNT;
  DELETE FROM class_slot_unavailabilities WHERE school_id = p_school_id AND class_section_id = p_class_section_id; GET DIAGNOSTICS c_cu = ROW_COUNT;
  DELETE FROM class_sections WHERE school_id = p_school_id AND id = p_class_section_id; GET DIAGNOSTICS c_del = ROW_COUNT;
  UPDATE schools SET scheduling_config_revision = scheduling_config_revision + 1, version_lock = version_lock + 1, updated_at = now() WHERE id = p_school_id;
  RETURN jsonb_build_object('deleted', c_del, 'locked_lessons', c_locks, 'teaching_assignments', c_assigns, 'subject_room_requirements', c_srr,
    'class_room_policies', c_crp, 'subject_slot_preferences', c_sp, 'subject_requirements', c_sr, 'class_slot_unavailabilities', c_cu);
END;
$$;

CREATE OR REPLACE FUNCTION "${appSchema}".fn_delete_standard_safe(
  p_school_id uuid,
  p_standard_id uuid,
  p_cascade boolean
)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path = "${appSchema}", pg_catalog AS $$
DECLARE
  v_cls uuid;
  c_classes integer := 0; c_srr integer := 0; c_sp integer := 0; c_elig integer := 0; c_sr integer := 0; c_del integer := 0;
BEGIN
  PERFORM 1 FROM schools WHERE id = p_school_id FOR NO KEY UPDATE;
  IF NOT EXISTS (SELECT 1 FROM standards WHERE school_id = p_school_id AND id = p_standard_id) THEN
    RAISE EXCEPTION 'NOT_FOUND' USING ERRCODE = 'P0002';
  END IF;
  SELECT count(*) INTO c_classes FROM class_sections WHERE school_id = p_school_id AND standard_id = p_standard_id;
  IF NOT p_cascade AND c_classes > 0 THEN
    RAISE EXCEPTION 'STANDARD_HAS_CLASSES' USING ERRCODE = '23514';
  END IF;
  FOR v_cls IN SELECT id FROM class_sections WHERE school_id = p_school_id AND standard_id = p_standard_id LOOP
    PERFORM fn_delete_class_section_safe(p_school_id, v_cls, true);
  END LOOP;
  DELETE FROM subject_room_requirements WHERE school_id = p_school_id AND standard_id = p_standard_id; GET DIAGNOSTICS c_srr = ROW_COUNT;
  DELETE FROM subject_slot_preferences WHERE school_id = p_school_id AND standard_id = p_standard_id; GET DIAGNOSTICS c_sp = ROW_COUNT;
  DELETE FROM teacher_subject_eligibilities WHERE school_id = p_school_id AND standard_id = p_standard_id; GET DIAGNOSTICS c_elig = ROW_COUNT;
  DELETE FROM subject_requirements WHERE school_id = p_school_id AND standard_id = p_standard_id; GET DIAGNOSTICS c_sr = ROW_COUNT;
  DELETE FROM standards WHERE school_id = p_school_id AND id = p_standard_id; GET DIAGNOSTICS c_del = ROW_COUNT;
  UPDATE schools SET scheduling_config_revision = scheduling_config_revision + 1, version_lock = version_lock + 1, updated_at = now() WHERE id = p_school_id;
  RETURN jsonb_build_object('deleted', c_del, 'class_sections', c_classes, 'subject_room_requirements', c_srr, 'subject_slot_preferences', c_sp,
    'teacher_subject_eligibilities', c_elig, 'subject_requirements', c_sr);
END;
$$;

CREATE OR REPLACE FUNCTION "${appSchema}".fn_delete_subject_safe(
  p_school_id uuid,
  p_subject_id uuid,
  p_cascade boolean
)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path = "${appSchema}", pg_catalog AS $$
DECLARE
  c_locks integer := 0; c_assigns integer := 0; c_srr integer := 0; c_sp integer := 0;
  c_elig integer := 0; c_sr integer := 0; c_del integer := 0;
BEGIN
  PERFORM 1 FROM schools WHERE id = p_school_id FOR NO KEY UPDATE;
  IF NOT EXISTS (SELECT 1 FROM subjects WHERE school_id = p_school_id AND id = p_subject_id) THEN
    RAISE EXCEPTION 'NOT_FOUND' USING ERRCODE = 'P0002';
  END IF;
  SELECT count(*) INTO c_assigns FROM teaching_assignments WHERE school_id = p_school_id AND subject_id = p_subject_id;
  IF NOT p_cascade AND c_assigns > 0 THEN
    RAISE EXCEPTION 'SUBJECT_HAS_DEPENDENCIES' USING ERRCODE = '23514';
  END IF;
  DELETE FROM locked_lessons ll USING teaching_assignments ta WHERE ll.school_id = p_school_id AND ta.school_id = p_school_id AND ll.teaching_assignment_id = ta.id AND ta.subject_id = p_subject_id; GET DIAGNOSTICS c_locks = ROW_COUNT;
  DELETE FROM teaching_assignments WHERE school_id = p_school_id AND subject_id = p_subject_id; GET DIAGNOSTICS c_assigns = ROW_COUNT;
  DELETE FROM subject_room_requirements WHERE school_id = p_school_id AND subject_id = p_subject_id; GET DIAGNOSTICS c_srr = ROW_COUNT;
  DELETE FROM subject_slot_preferences WHERE school_id = p_school_id AND subject_id = p_subject_id; GET DIAGNOSTICS c_sp = ROW_COUNT;
  DELETE FROM teacher_subject_eligibilities WHERE school_id = p_school_id AND subject_id = p_subject_id; GET DIAGNOSTICS c_elig = ROW_COUNT;
  DELETE FROM subject_requirements WHERE school_id = p_school_id AND subject_id = p_subject_id; GET DIAGNOSTICS c_sr = ROW_COUNT;
  DELETE FROM subjects WHERE school_id = p_school_id AND id = p_subject_id; GET DIAGNOSTICS c_del = ROW_COUNT;
  UPDATE schools SET scheduling_config_revision = scheduling_config_revision + 1, version_lock = version_lock + 1, updated_at = now() WHERE id = p_school_id;
  RETURN jsonb_build_object('deleted', c_del, 'locked_lessons', c_locks, 'teaching_assignments', c_assigns, 'subject_room_requirements', c_srr,
    'subject_slot_preferences', c_sp, 'teacher_subject_eligibilities', c_elig, 'subject_requirements', c_sr);
END;
$$;

CREATE OR REPLACE FUNCTION "${appSchema}".fn_delete_room_safe(
  p_school_id uuid,
  p_room_id uuid,
  p_cascade boolean
)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path = "${appSchema}", pg_catalog AS $$
DECLARE
  c_lr integer := 0; c_mand integer := 0; c_pref integer := 0; c_home integer := 0; c_rao integer := 0; c_del integer := 0;
BEGIN
  PERFORM 1 FROM schools WHERE id = p_school_id FOR NO KEY UPDATE;
  IF NOT EXISTS (SELECT 1 FROM rooms WHERE school_id = p_school_id AND id = p_room_id) THEN
    RAISE EXCEPTION 'NOT_FOUND' USING ERRCODE = 'P0002';
  END IF;
  SELECT count(*) INTO c_mand FROM subject_room_requirements WHERE school_id = p_school_id AND mandatory_room_id = p_room_id;
  SELECT count(*) INTO c_lr FROM locked_lesson_rooms WHERE school_id = p_school_id AND room_id = p_room_id;
  IF NOT p_cascade AND (c_mand > 0 OR c_lr > 0) THEN
    RAISE EXCEPTION 'ROOM_HAS_DEPENDENCIES' USING ERRCODE = '23514';
  END IF;
  DELETE FROM locked_lesson_rooms WHERE school_id = p_school_id AND room_id = p_room_id; GET DIAGNOSTICS c_lr = ROW_COUNT;
  UPDATE subject_room_requirements SET mandatory_room_id = NULL, updated_at = now() WHERE school_id = p_school_id AND mandatory_room_id = p_room_id; GET DIAGNOSTICS c_mand = ROW_COUNT;
  UPDATE subject_room_requirements SET preferred_room_id = NULL, updated_at = now() WHERE school_id = p_school_id AND preferred_room_id = p_room_id; GET DIAGNOSTICS c_pref = ROW_COUNT;
  UPDATE class_room_policies SET home_room_id = NULL, updated_at = now() WHERE school_id = p_school_id AND home_room_id = p_room_id; GET DIAGNOSTICS c_home = ROW_COUNT;
  DELETE FROM room_availability_overrides WHERE school_id = p_school_id AND room_id = p_room_id; GET DIAGNOSTICS c_rao = ROW_COUNT;
  DELETE FROM rooms WHERE school_id = p_school_id AND id = p_room_id; GET DIAGNOSTICS c_del = ROW_COUNT;
  UPDATE schools SET scheduling_config_revision = scheduling_config_revision + 1, version_lock = version_lock + 1, updated_at = now() WHERE id = p_school_id;
  RETURN jsonb_build_object('deleted', c_del, 'locked_lesson_rooms', c_lr, 'subject_mandatory_cleared', c_mand, 'subject_preferred_cleared', c_pref,
    'class_home_room_cleared', c_home, 'room_availability_overrides', c_rao);
END;
$$;

CREATE OR REPLACE FUNCTION "${appSchema}".fn_delete_simple_scoped_record(
  p_school_id uuid,
  p_kind text,
  p_record_id uuid
)
RETURNS integer LANGUAGE plpgsql SECURITY DEFINER SET search_path = "${appSchema}", pg_catalog AS $$
DECLARE
  v_deleted integer := 0;
  v_children integer := 0;
  v_is_default boolean := false;
BEGIN
  PERFORM 1 FROM schools WHERE id = p_school_id FOR NO KEY UPDATE;
  IF p_kind = 'teacher_absence' THEN
    DELETE FROM teacher_absences WHERE school_id = p_school_id AND id = p_record_id;
    GET DIAGNOSTICS v_deleted = ROW_COUNT;
  ELSIF p_kind = 'import_batch' THEN
    DELETE FROM import_batches WHERE school_id = p_school_id AND id = p_record_id;
    GET DIAGNOSTICS v_deleted = ROW_COUNT;
  ELSIF p_kind = 'scheduling_rule_profile' THEN
    SELECT is_default INTO v_is_default FROM scheduling_rule_profiles WHERE school_id = p_school_id AND id = p_record_id;
    IF NOT FOUND THEN RETURN 0; END IF;
    IF v_is_default THEN RAISE EXCEPTION 'DEFAULT_RULE_PROFILE' USING ERRCODE = '23514'; END IF;
    DELETE FROM scheduling_rule_profiles WHERE school_id = p_school_id AND id = p_record_id;
    GET DIAGNOSTICS v_deleted = ROW_COUNT;
  ELSIF p_kind = 'empty_academic_year' THEN
    IF NOT EXISTS (SELECT 1 FROM academic_years WHERE school_id = p_school_id AND id = p_record_id) THEN RETURN 0; END IF;
    SELECT (SELECT count(*) FROM standards WHERE school_id = p_school_id AND academic_year_id = p_record_id)
         + (SELECT count(*) FROM generation_jobs WHERE school_id = p_school_id AND academic_year_id = p_record_id)
         + (SELECT count(*) FROM timetable_versions WHERE school_id = p_school_id AND academic_year_id = p_record_id)
         + (SELECT count(*) FROM import_batches WHERE school_id = p_school_id AND academic_year_id = p_record_id)
    INTO v_children;
    IF v_children > 0 THEN RAISE EXCEPTION 'ACADEMIC_YEAR_NOT_EMPTY' USING ERRCODE = '23514'; END IF;
    DELETE FROM teacher_slot_preferences WHERE school_id = p_school_id AND academic_year_id = p_record_id;
    DELETE FROM teacher_workload_policies WHERE school_id = p_school_id AND academic_year_id = p_record_id;
    DELETE FROM scheduling_rule_profiles WHERE school_id = p_school_id AND academic_year_id = p_record_id;
    DELETE FROM substitution_policies WHERE school_id = p_school_id AND academic_year_id = p_record_id;
    DELETE FROM room_availability_overrides WHERE school_id = p_school_id AND academic_year_id = p_record_id;
    DELETE FROM time_slots WHERE school_id = p_school_id AND academic_year_id = p_record_id;
    DELETE FROM working_day_layouts WHERE school_id = p_school_id AND academic_year_id = p_record_id;
    DELETE FROM academic_terms WHERE school_id = p_school_id AND academic_year_id = p_record_id;
    DELETE FROM academic_years WHERE school_id = p_school_id AND id = p_record_id;
    GET DIAGNOSTICS v_deleted = ROW_COUNT;
    UPDATE schools SET scheduling_config_revision = scheduling_config_revision + 1, version_lock = version_lock + 1, updated_at = now() WHERE id = p_school_id;
  ELSE
    RAISE EXCEPTION 'INVALID_ENTITY_KIND' USING ERRCODE = '22023';
  END IF;
  RETURN v_deleted;
END;
$$;

-- 8. Controlled Reset Option A: Clear generated timetables (optional academic_year_id & include_published)
CREATE OR REPLACE FUNCTION "${appSchema}".fn_purge_school_timetables(
  p_school_id uuid,
  p_academic_year_id uuid,
  p_include_published boolean
)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path = "${appSchema}", pg_catalog AS $$
DECLARE
  c_sub_assignments integer := 0;
  c_sub_plans integer := 0;
  c_tv_revisions integer := 0;
  c_tv_versions integer := 0;
  c_gen_alts integer := 0;
  c_gen_jobs integer := 0;
BEGIN
  PERFORM 1 FROM schools WHERE id = p_school_id FOR UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'SCHOOL_NOT_FOUND' USING ERRCODE = 'P0002';
  END IF;

  IF EXISTS (
    SELECT 1 FROM generation_jobs
    WHERE school_id = p_school_id
      AND (p_academic_year_id IS NULL OR academic_year_id = p_academic_year_id)
      AND status IN ('QUEUED', 'RUNNING')
  ) THEN
    RAISE EXCEPTION 'ACTIVE_GENERATION_JOB' USING ERRCODE = '55P03';
  END IF;

  IF p_include_published THEN
    DELETE FROM substitution_assignments sa
    USING substitution_plans sp
    WHERE sa.school_id = p_school_id
      AND sp.school_id = p_school_id
      AND sa.plan_id = sp.id
      AND (p_academic_year_id IS NULL OR sp.academic_year_id = p_academic_year_id);
    GET DIAGNOSTICS c_sub_assignments = ROW_COUNT;

    DELETE FROM substitution_plans
    WHERE school_id = p_school_id
      AND (p_academic_year_id IS NULL OR academic_year_id = p_academic_year_id);
    GET DIAGNOSTICS c_sub_plans = ROW_COUNT;

    DELETE FROM timetable_revisions tr
    USING timetable_versions tv
    WHERE tr.school_id = p_school_id
      AND tv.school_id = p_school_id
      AND tr.timetable_version_id = tv.id
      AND (p_academic_year_id IS NULL OR tv.academic_year_id = p_academic_year_id);
    GET DIAGNOSTICS c_tv_revisions = ROW_COUNT;

    PERFORM set_config('ism.allow_controlled_timetable_delete', 'on', true);
    DELETE FROM timetable_versions
    WHERE school_id = p_school_id
      AND (p_academic_year_id IS NULL OR academic_year_id = p_academic_year_id);
    GET DIAGNOSTICS c_tv_versions = ROW_COUNT;
    PERFORM set_config('ism.allow_controlled_timetable_delete', 'off', true);
  ELSE
    DELETE FROM timetable_revisions tr
    USING timetable_versions tv
    WHERE tr.school_id = p_school_id
      AND tv.school_id = p_school_id
      AND tr.timetable_version_id = tv.id
      AND tv.status = 'DRAFT'
      AND (p_academic_year_id IS NULL OR tv.academic_year_id = p_academic_year_id);
    GET DIAGNOSTICS c_tv_revisions = ROW_COUNT;

    DELETE FROM timetable_versions
    WHERE school_id = p_school_id
      AND status = 'DRAFT'
      AND (p_academic_year_id IS NULL OR academic_year_id = p_academic_year_id);
    GET DIAGNOSTICS c_tv_versions = ROW_COUNT;
  END IF;

  DELETE FROM generation_job_alternatives
  WHERE school_id = p_school_id
    AND (p_academic_year_id IS NULL OR academic_year_id = p_academic_year_id);
  GET DIAGNOSTICS c_gen_alts = ROW_COUNT;

  DELETE FROM generation_jobs
  WHERE school_id = p_school_id
    AND (p_academic_year_id IS NULL OR academic_year_id = p_academic_year_id);
  GET DIAGNOSTICS c_gen_jobs = ROW_COUNT;

  UPDATE schools
  SET scheduling_config_revision = scheduling_config_revision + 1,
      version_lock = version_lock + 1,
      updated_at = now()
  WHERE id = p_school_id;

  RETURN jsonb_build_object(
    'substitution_assignments', c_sub_assignments,
    'substitution_plans', c_sub_plans,
    'timetable_revisions', c_tv_revisions,
    'timetable_versions', c_tv_versions,
    'generation_job_alternatives', c_gen_alts,
    'generation_jobs', c_gen_jobs
  );
END;
$$;

-- 9. Controlled Reset Option B: Reset a single academic year (preserves shared school-level entities)
CREATE OR REPLACE FUNCTION "${appSchema}".fn_purge_academic_year_data(
  p_school_id uuid,
  p_academic_year_id uuid,
  p_remove_academic_year boolean
)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path = "${appSchema}", pg_catalog AS $$
DECLARE
  c_sub_assignments integer := 0;
  c_sub_plans integer := 0;
  c_absences integer := 0;
  c_sub_policies integer := 0;
  c_imports integer := 0;
  c_tv_revisions integer := 0;
  c_tv_versions integer := 0;
  c_gen_alts integer := 0;
  c_gen_jobs integer := 0;
  c_locked_rooms integer := 0;
  c_locked_slots integer := 0;
  c_locked integer := 0;
  c_subj_prefs integer := 0;
  c_rule_profiles integer := 0;
  c_assignments integer := 0;
  c_subj_room_reqs integer := 0;
  c_class_room_pol integer := 0;
  c_room_avail integer := 0;
  c_elig integer := 0;
  c_subj_reqs integer := 0;
  c_class_unavail integer := 0;
  c_classes integer := 0;
  c_standards integer := 0;
  c_teacher_prefs integer := 0;
  c_teacher_wl integer := 0;
  c_time_slots integer := 0;
  c_working_days integer := 0;
  c_terms integer := 0;
  c_years integer := 0;
BEGIN
  PERFORM 1 FROM schools WHERE id = p_school_id FOR UPDATE;
  IF NOT EXISTS (SELECT 1 FROM academic_years WHERE school_id = p_school_id AND id = p_academic_year_id) THEN
    RAISE EXCEPTION 'ACADEMIC_YEAR_NOT_FOUND' USING ERRCODE = 'P0002';
  END IF;

  IF EXISTS (
    SELECT 1 FROM generation_jobs
    WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id
      AND status IN ('QUEUED', 'RUNNING')
  ) THEN
    RAISE EXCEPTION 'ACTIVE_GENERATION_JOB' USING ERRCODE = '55P03';
  END IF;

  DELETE FROM substitution_assignments sa
  USING substitution_plans sp
  WHERE sa.school_id = p_school_id AND sp.school_id = p_school_id
    AND sa.plan_id = sp.id AND sp.academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_sub_assignments = ROW_COUNT;

  DELETE FROM substitution_plans WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_sub_plans = ROW_COUNT;

  DELETE FROM teacher_absences WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_absences = ROW_COUNT;

  DELETE FROM substitution_policies WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_sub_policies = ROW_COUNT;

  DELETE FROM import_batches WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_imports = ROW_COUNT;

  DELETE FROM timetable_revisions tr
  USING timetable_versions tv
  WHERE tr.school_id = p_school_id AND tv.school_id = p_school_id
    AND tr.timetable_version_id = tv.id AND tv.academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_tv_revisions = ROW_COUNT;

  PERFORM set_config('ism.allow_controlled_timetable_delete', 'on', true);
  DELETE FROM timetable_versions WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_tv_versions = ROW_COUNT;
  PERFORM set_config('ism.allow_controlled_timetable_delete', 'off', true);

  DELETE FROM generation_job_alternatives WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_gen_alts = ROW_COUNT;

  DELETE FROM generation_jobs WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_gen_jobs = ROW_COUNT;

  DELETE FROM locked_lesson_rooms WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_locked_rooms = ROW_COUNT;

  DELETE FROM locked_lesson_slots WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_locked_slots = ROW_COUNT;

  DELETE FROM locked_lessons WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_locked = ROW_COUNT;

  DELETE FROM subject_slot_preferences WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_subj_prefs = ROW_COUNT;

  DELETE FROM scheduling_rule_profiles WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_rule_profiles = ROW_COUNT;

  DELETE FROM teaching_assignments WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_assignments = ROW_COUNT;

  DELETE FROM subject_room_requirements WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_subj_room_reqs = ROW_COUNT;

  DELETE FROM class_room_policies WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_class_room_pol = ROW_COUNT;

  DELETE FROM room_availability_overrides WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_room_avail = ROW_COUNT;

  DELETE FROM teacher_subject_eligibilities WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_elig = ROW_COUNT;

  DELETE FROM subject_requirements WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_subj_reqs = ROW_COUNT;

  DELETE FROM class_slot_unavailabilities WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_class_unavail = ROW_COUNT;

  DELETE FROM class_sections WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_classes = ROW_COUNT;

  DELETE FROM standards WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_standards = ROW_COUNT;

  DELETE FROM teacher_slot_preferences WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_teacher_prefs = ROW_COUNT;

  DELETE FROM teacher_workload_policies WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_teacher_wl = ROW_COUNT;

  DELETE FROM time_slots WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_time_slots = ROW_COUNT;

  DELETE FROM working_day_layouts WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_working_days = ROW_COUNT;

  DELETE FROM academic_terms WHERE school_id = p_school_id AND academic_year_id = p_academic_year_id;
  GET DIAGNOSTICS c_terms = ROW_COUNT;

  IF p_remove_academic_year THEN
    DELETE FROM academic_years WHERE school_id = p_school_id AND id = p_academic_year_id;
    GET DIAGNOSTICS c_years = ROW_COUNT;
  ELSE
    UPDATE academic_years
    SET calendar_revision = calendar_revision + 1,
        version_lock = version_lock + 1,
        updated_at = now()
    WHERE school_id = p_school_id AND id = p_academic_year_id;
  END IF;

  UPDATE schools
  SET scheduling_config_revision = scheduling_config_revision + 1,
      version_lock = version_lock + 1,
      updated_at = now()
  WHERE id = p_school_id;

  RETURN jsonb_build_object(
    'substitution_assignments', c_sub_assignments,
    'substitution_plans', c_sub_plans,
    'teacher_absences', c_absences,
    'substitution_policies', c_sub_policies,
    'import_batches', c_imports,
    'timetable_revisions', c_tv_revisions,
    'timetable_versions', c_tv_versions,
    'generation_job_alternatives', c_gen_alts,
    'generation_jobs', c_gen_jobs,
    'locked_lesson_rooms', c_locked_rooms,
    'locked_lesson_slots', c_locked_slots,
    'locked_lessons', c_locked,
    'subject_slot_preferences', c_subj_prefs,
    'scheduling_rule_profiles', c_rule_profiles,
    'teaching_assignments', c_assignments,
    'subject_room_requirements', c_subj_room_reqs,
    'class_room_policies', c_class_room_pol,
    'room_availability_overrides', c_room_avail,
    'teacher_subject_eligibilities', c_elig,
    'subject_requirements', c_subj_reqs,
    'class_slot_unavailabilities', c_class_unavail,
    'class_sections', c_classes,
    'standards', c_standards,
    'teacher_slot_preferences', c_teacher_prefs,
    'teacher_workload_policies', c_teacher_wl,
    'time_slots', c_time_slots,
    'working_day_layouts', c_working_days,
    'academic_terms', c_terms,
    'academic_years', c_years
  );
END;
$$;

-- 10. Controlled Reset Option C: Complete school operational data reset (preserves owner identity & school)
CREATE OR REPLACE FUNCTION "${appSchema}".fn_purge_school_operational_data(
  p_school_id uuid
)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path = "${appSchema}", pg_catalog AS $$
DECLARE
  c_sub_assignments integer := 0;
  c_sub_plans integer := 0;
  c_absences integer := 0;
  c_sub_policies integer := 0;
  c_imports integer := 0;
  c_tv_revisions integer := 0;
  c_tv_versions integer := 0;
  c_gen_alts integer := 0;
  c_gen_jobs integer := 0;
  c_locked_rooms integer := 0;
  c_locked_slots integer := 0;
  c_locked integer := 0;
  c_subj_prefs integer := 0;
  c_rule_profiles integer := 0;
  c_assignments integer := 0;
  c_subj_room_reqs integer := 0;
  c_class_room_pol integer := 0;
  c_room_avail integer := 0;
  c_elig integer := 0;
  c_subj_reqs integer := 0;
  c_class_unavail integer := 0;
  c_classes integer := 0;
  c_standards integer := 0;
  c_teacher_prefs integer := 0;
  c_teacher_wl integer := 0;
  c_time_slots integer := 0;
  c_working_days integer := 0;
  c_terms integer := 0;
  c_years integer := 0;
  c_rooms integer := 0;
  c_room_settings integer := 0;
  c_subjects integer := 0;
  c_teachers integer := 0;
BEGIN
  PERFORM 1 FROM schools WHERE id = p_school_id FOR UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'SCHOOL_NOT_FOUND' USING ERRCODE = 'P0002';
  END IF;

  IF EXISTS (
    SELECT 1 FROM generation_jobs
    WHERE school_id = p_school_id AND status IN ('QUEUED', 'RUNNING')
  ) THEN
    RAISE EXCEPTION 'ACTIVE_GENERATION_JOB' USING ERRCODE = '55P03';
  END IF;

  DELETE FROM substitution_assignments WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_sub_assignments = ROW_COUNT;

  DELETE FROM substitution_plans WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_sub_plans = ROW_COUNT;

  DELETE FROM teacher_absences WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_absences = ROW_COUNT;

  DELETE FROM substitution_policies WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_sub_policies = ROW_COUNT;

  DELETE FROM import_batches WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_imports = ROW_COUNT;

  DELETE FROM timetable_revisions WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_tv_revisions = ROW_COUNT;

  PERFORM set_config('ism.allow_controlled_timetable_delete', 'on', true);
  DELETE FROM timetable_versions WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_tv_versions = ROW_COUNT;
  PERFORM set_config('ism.allow_controlled_timetable_delete', 'off', true);

  DELETE FROM generation_job_alternatives WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_gen_alts = ROW_COUNT;

  DELETE FROM generation_jobs WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_gen_jobs = ROW_COUNT;

  DELETE FROM locked_lesson_rooms WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_locked_rooms = ROW_COUNT;

  DELETE FROM locked_lesson_slots WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_locked_slots = ROW_COUNT;

  DELETE FROM locked_lessons WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_locked = ROW_COUNT;

  DELETE FROM subject_slot_preferences WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_subj_prefs = ROW_COUNT;

  DELETE FROM scheduling_rule_profiles WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_rule_profiles = ROW_COUNT;

  DELETE FROM teaching_assignments WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_assignments = ROW_COUNT;

  DELETE FROM subject_room_requirements WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_subj_room_reqs = ROW_COUNT;

  DELETE FROM class_room_policies WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_class_room_pol = ROW_COUNT;

  DELETE FROM room_availability_overrides WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_room_avail = ROW_COUNT;

  DELETE FROM teacher_subject_eligibilities WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_elig = ROW_COUNT;

  DELETE FROM subject_requirements WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_subj_reqs = ROW_COUNT;

  DELETE FROM class_slot_unavailabilities WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_class_unavail = ROW_COUNT;

  DELETE FROM class_sections WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_classes = ROW_COUNT;

  DELETE FROM standards WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_standards = ROW_COUNT;

  DELETE FROM teacher_slot_preferences WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_teacher_prefs = ROW_COUNT;

  DELETE FROM teacher_workload_policies WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_teacher_wl = ROW_COUNT;

  DELETE FROM time_slots WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_time_slots = ROW_COUNT;

  DELETE FROM working_day_layouts WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_working_days = ROW_COUNT;

  DELETE FROM academic_terms WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_terms = ROW_COUNT;

  DELETE FROM academic_years WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_years = ROW_COUNT;

  DELETE FROM rooms WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_rooms = ROW_COUNT;

  DELETE FROM room_settings WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_room_settings = ROW_COUNT;

  DELETE FROM subjects WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_subjects = ROW_COUNT;

  DELETE FROM teachers WHERE school_id = p_school_id;
  GET DIAGNOSTICS c_teachers = ROW_COUNT;

  -- Restore school_settings to fresh-registration defaults
  UPDATE school_settings
  SET unused_slot_policy = 'PREFER_END_OF_DAY',
      break_resets_consecutive = true,
      max_active_generation_jobs = 1,
      default_time_budget_seconds = 90,
      default_max_consecutive_periods = 3,
      updated_at = now(),
      version_lock = version_lock + 1
  WHERE school_id = p_school_id;

  -- Advance both config revision and reset epoch to fence stale workers and tabs
  UPDATE schools
  SET scheduling_config_revision = scheduling_config_revision + 1,
      data_reset_epoch = data_reset_epoch + 1,
      version_lock = version_lock + 1,
      updated_at = now()
  WHERE id = p_school_id;

  RETURN jsonb_build_object(
    'substitution_assignments', c_sub_assignments,
    'substitution_plans', c_sub_plans,
    'teacher_absences', c_absences,
    'substitution_policies', c_sub_policies,
    'import_batches', c_imports,
    'timetable_revisions', c_tv_revisions,
    'timetable_versions', c_tv_versions,
    'generation_job_alternatives', c_gen_alts,
    'generation_jobs', c_gen_jobs,
    'locked_lesson_rooms', c_locked_rooms,
    'locked_lesson_slots', c_locked_slots,
    'locked_lessons', c_locked,
    'subject_slot_preferences', c_subj_prefs,
    'scheduling_rule_profiles', c_rule_profiles,
    'teaching_assignments', c_assignments,
    'subject_room_requirements', c_subj_room_reqs,
    'class_room_policies', c_class_room_pol,
    'room_availability_overrides', c_room_avail,
    'teacher_subject_eligibilities', c_elig,
    'subject_requirements', c_subj_reqs,
    'class_slot_unavailabilities', c_class_unavail,
    'class_sections', c_classes,
    'standards', c_standards,
    'teacher_slot_preferences', c_teacher_prefs,
    'teacher_workload_policies', c_teacher_wl,
    'time_slots', c_time_slots,
    'working_day_layouts', c_working_days,
    'academic_terms', c_terms,
    'academic_years', c_years,
    'rooms', c_rooms,
    'room_settings', c_room_settings,
    'subjects', c_subjects,
    'teachers', c_teachers
  );
END;
$$;

-- 11. Controlled Reset Option D: Permanent single-owner account & school closure
--     Physically removes all operational data & memberships, closes school tombstone
--     (preserving audit_events FK integrity), scrubs user PII, frees original email,
--     and invalidates all user sessions.
CREATE OR REPLACE FUNCTION "${appSchema}".fn_delete_owner_account_and_school(
  p_school_id uuid,
  p_actor_user_id uuid
)
RETURNS jsonb LANGUAGE plpgsql SECURITY DEFINER SET search_path = "${appSchema}", pg_catalog AS $$
DECLARE
  v_counts jsonb;
  v_other_schools integer := 0;
  v_other_members integer := 0;
  v_sessions_deleted integer := 0;
BEGIN
  PERFORM 1 FROM schools WHERE id = p_school_id FOR UPDATE;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'SCHOOL_NOT_FOUND' USING ERRCODE = 'P0002';
  END IF;

  IF NOT EXISTS (
    SELECT 1 FROM school_memberships
    WHERE school_id = p_school_id AND user_id = p_actor_user_id AND is_active = true AND role = 'PRINCIPAL'
  ) THEN
    RAISE EXCEPTION 'NOT_AUTHORIZED' USING ERRCODE = '42501';
  END IF;

  SELECT count(*) INTO v_other_schools
  FROM school_memberships
  WHERE user_id = p_actor_user_id AND school_id <> p_school_id AND is_active = true;
  IF v_other_schools > 0 THEN
    RAISE EXCEPTION 'ACCOUNT_HAS_MULTIPLE_SCHOOLS' USING ERRCODE = '23514';
  END IF;

  SELECT count(*) INTO v_other_members
  FROM school_memberships
  WHERE school_id = p_school_id AND user_id <> p_actor_user_id AND is_active = true;
  IF v_other_members > 0 THEN
    RAISE EXCEPTION 'SCHOOL_HAS_OTHER_MEMBERS' USING ERRCODE = '23514';
  END IF;

  v_counts := fn_purge_school_operational_data(p_school_id);

  DELETE FROM school_settings WHERE school_id = p_school_id;
  DELETE FROM school_memberships WHERE school_id = p_school_id;
  DELETE FROM data_management_confirmations WHERE school_id = p_school_id OR actor_user_id = p_actor_user_id;

  UPDATE schools
  SET name = 'Deleted school',
      timezone = 'UTC',
      address = NULL,
      contact_email = NULL,
      contact_phone = NULL,
      status = 'CLOSED',
      scheduling_config_revision = scheduling_config_revision + 1,
      data_reset_epoch = data_reset_epoch + 1,
      version_lock = version_lock + 1,
      updated_at = now()
  WHERE id = p_school_id;

  DELETE FROM spring_session WHERE principal_name = p_actor_user_id::text;
  GET DIAGNOSTICS v_sessions_deleted = ROW_COUNT;

  UPDATE users
  SET email = 'deleted-' || p_actor_user_id::text || '@deleted.invalid',
      display_name = 'Deleted user',
      password_hash = '!DELETED!',
      is_active = false,
      last_login_at = NULL,
      version_lock = version_lock + 1,
      updated_at = now()
  WHERE id = p_actor_user_id;

  RETURN v_counts || jsonb_build_object('sessions_revoked', v_sessions_deleted, 'school_closed', 1, 'account_anonymized', 1);
END;
$$;

-- Restrict EXECUTE strictly to runtime role (never PUBLIC)
REVOKE ALL ON FUNCTION "${appSchema}".fn_delete_timetable_draft(uuid, uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION "${appSchema}".fn_delete_generation_job(uuid, uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION "${appSchema}".fn_delete_substitution_plan(uuid, uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION "${appSchema}".fn_delete_teacher_safe(uuid, uuid, boolean, boolean) FROM PUBLIC;
REVOKE ALL ON FUNCTION "${appSchema}".fn_delete_class_section_safe(uuid, uuid, boolean) FROM PUBLIC;
REVOKE ALL ON FUNCTION "${appSchema}".fn_delete_standard_safe(uuid, uuid, boolean) FROM PUBLIC;
REVOKE ALL ON FUNCTION "${appSchema}".fn_delete_subject_safe(uuid, uuid, boolean) FROM PUBLIC;
REVOKE ALL ON FUNCTION "${appSchema}".fn_delete_room_safe(uuid, uuid, boolean) FROM PUBLIC;
REVOKE ALL ON FUNCTION "${appSchema}".fn_delete_simple_scoped_record(uuid, text, uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION "${appSchema}".fn_purge_school_timetables(uuid, uuid, boolean) FROM PUBLIC;
REVOKE ALL ON FUNCTION "${appSchema}".fn_purge_academic_year_data(uuid, uuid, boolean) FROM PUBLIC;
REVOKE ALL ON FUNCTION "${appSchema}".fn_purge_school_operational_data(uuid) FROM PUBLIC;
REVOKE ALL ON FUNCTION "${appSchema}".fn_delete_owner_account_and_school(uuid, uuid) FROM PUBLIC;

GRANT EXECUTE ON FUNCTION "${appSchema}".fn_delete_timetable_draft(uuid, uuid) TO "${appRuntimeRole}";
GRANT EXECUTE ON FUNCTION "${appSchema}".fn_delete_generation_job(uuid, uuid) TO "${appRuntimeRole}";
GRANT EXECUTE ON FUNCTION "${appSchema}".fn_delete_substitution_plan(uuid, uuid) TO "${appRuntimeRole}";
GRANT EXECUTE ON FUNCTION "${appSchema}".fn_delete_teacher_safe(uuid, uuid, boolean, boolean) TO "${appRuntimeRole}";
GRANT EXECUTE ON FUNCTION "${appSchema}".fn_delete_class_section_safe(uuid, uuid, boolean) TO "${appRuntimeRole}";
GRANT EXECUTE ON FUNCTION "${appSchema}".fn_delete_standard_safe(uuid, uuid, boolean) TO "${appRuntimeRole}";
GRANT EXECUTE ON FUNCTION "${appSchema}".fn_delete_subject_safe(uuid, uuid, boolean) TO "${appRuntimeRole}";
GRANT EXECUTE ON FUNCTION "${appSchema}".fn_delete_room_safe(uuid, uuid, boolean) TO "${appRuntimeRole}";
GRANT EXECUTE ON FUNCTION "${appSchema}".fn_delete_simple_scoped_record(uuid, text, uuid) TO "${appRuntimeRole}";
GRANT EXECUTE ON FUNCTION "${appSchema}".fn_purge_school_timetables(uuid, uuid, boolean) TO "${appRuntimeRole}";
GRANT EXECUTE ON FUNCTION "${appSchema}".fn_purge_academic_year_data(uuid, uuid, boolean) TO "${appRuntimeRole}";
GRANT EXECUTE ON FUNCTION "${appSchema}".fn_purge_school_operational_data(uuid) TO "${appRuntimeRole}";
GRANT EXECUTE ON FUNCTION "${appSchema}".fn_delete_owner_account_and_school(uuid, uuid) TO "${appRuntimeRole}";
