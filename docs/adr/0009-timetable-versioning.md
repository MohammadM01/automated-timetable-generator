# ADR-0009: Timetable Versioning, Occupancy & Publication Exclusivity

- **Status:** `PROPOSED`
- **Date:** 2026-12-27

## Context
A timetable system must store multiple competing solver candidates, allow manual draft edits without altering live schedules, prevent overlapping double/triple lessons, freeze historical published labels, block stale publishes, and forbid overlapping effective date ranges.

## Problem
How should candidates, versions, multi-period lessons, validation proofs, and publications be modeled cleanly in PostgreSQL?

## Decision
1. Store unified **`timetable_versions`** (`CANDIDATE`, `DRAFT`, `PUBLISHED`, `SUPERSEDED`, `ARCHIVED`) tracking `source_config_revision`, `validated_config_revision`, and `content_revision`.
2. Store **`scheduled_lessons`** (logical block placements) **plus** explicit per-slot **`scheduled_lesson_slots`** rows linked by a **7-column composite FK** `(school_id, academic_year_id, timetable_version_id, scheduled_lesson_id, class_section_id, teacher_id, duration_periods)` + `CHECK (slot_offset >= 0 AND slot_offset < duration_periods)` + version-scoped B-tree `UNIQUE` constraints on `(school_id, timetable_version_id, time_slot_id, class_section_id)` and `(..., teacher_id)`. Exact count / continuity / break boundaries enforced transactionally + by the Independent Validator pre-publish gate.
3. Track auditable **`timetable_validations`** bound to exact `(content_revision, config_revision)`.
4. Track **`timetable_publications`** (`timetable_scope = 'WHOLE_SCHOOL'` in V1.0, serialized by locking `academic_years` `FOR UPDATE`) with PostgreSQL `daterange` + **GiST `EXCLUDE USING gist`** (`btree_gist`) preventing overlapping `ACTIVE`/`SCHEDULED` scopes (`ON DELETE RESTRICT` protecting history).
5. Freeze display labels (`BR-021`, `OQ-014`) on publish.

## Alternatives Considered
1. **Unique key on `start_time_slot_id` only:** *Rejected* — **broken** for double/triple lessons (misses overlap on 2nd/3rd occupied period!).
2. **`int4range` GiST exclusion on `scheduled_lessons`:** *Rejected for V1* — awkward break-gap handling, trickier ORM mapping, harder co-teaching migration.
3. **Separate `candidate_tables` vs `published_tables`:** *Rejected* — duplicates schema/queries and forces bulk row copying on publish.

## Benefits
- Airtight collision prevention across single, double, and triple lessons scoped cleanly per version.
- Zero row copying during publication (atomic pointer/status update + label freeze!).
- Non-overlapping immediate AND future effective dates enforced by PostgreSQL itself.
- Clean future extension path to co-teaching/split groups (`scheduled_lesson_slot_teachers`) and rooms (`room_id`).

## Disadvantages
- `scheduled_lesson_slots` adds `duration` lightweight occupancy rows (`1,096`/version for medium school).
- Requires standard `btree_gist` PostgreSQL extension for publication `daterange` exclusion.

## Security Implications
- Every publication references a passing `validation_record_id` scoped to the same `(school_id, timetable_version_id)`.

## Performance Implications
- Slot-indexed teacher/class timetable queries stay tiny and fast (`~25–50` rows/week); exact plans verified later via `EXPLAIN ANALYZE`.

## Operational Consequences
- Draft edits must update `scheduled_lessons` and `scheduled_lesson_slots` inside one atomic TX and bump `content_revision`.

## Conditions for Revisiting
- If V1.2 co-teaching arrives, move `teacher_id` uniqueness to `scheduled_lesson_slot_teachers` (clean forward migration).
