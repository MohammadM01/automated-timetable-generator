-- =============================================================================
-- Flyway V17: Individual Excel Import Modes & Optional Academic Year
-- =============================================================================
-- Preserves V1-V16 strictly untouched.
-- 1. Adds UPDATE_ONLY to import_batches.conflict_mode so schools can explicitly
--    choose: Create-only, Update-only, or Create & Update.
-- 2. Allows import_batches.academic_year_id to be NULL for school-level imports
--    (e.g., Teachers, Subjects) when no academic year is required or created yet.
--    Existing foreign key fk_ib_academic_year uses MATCH SIMPLE, so NULL skips
--    the FK check while every non-NULL academic_year_id remains strictly scoped.
-- =============================================================================

ALTER TABLE "${appSchema}".import_batches
    DROP CONSTRAINT IF EXISTS ck_ib_conflict_mode,
    ADD CONSTRAINT ck_ib_conflict_mode
        CHECK (conflict_mode IN ('CREATE_ONLY', 'UPDATE_ONLY', 'CREATE_AND_UPDATE'));

ALTER TABLE "${appSchema}".import_batches
    ALTER COLUMN academic_year_id DROP NOT NULL;
