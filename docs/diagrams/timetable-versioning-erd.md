# ER Diagram: Timetable Versioning, Occupancy, Validation & Publication

**Document Status:** `PROPOSED` (Phase 3 Design)

## 1. Purpose
Models immutable/draft timetable versions, multi-period lesson placements, explicit per-slot collision enforcement (`scheduled_lesson_slots`), auditable revision-bound validations, and non-overlapping `daterange` publications.

## 2. Mermaid Diagram

```mermaid
erDiagram
    generation_jobs {
        uuid id PK
        uuid school_id FK
    }
    timetable_versions {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        uuid generation_job_id FK
        uuid source_snapshot_id FK
        uuid base_version_id FK
        integer version_number
        varchar version_kind
        bigint source_config_revision
        bigint validated_config_revision
        bigint content_revision
        integer quality_penalty_total
        jsonb historical_labels_jsonb
        bigint version_lock
    }
    scheduled_lessons {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        uuid timetable_version_id FK
        uuid teaching_assignment_id FK
        uuid class_section_id FK
        uuid subject_id FK
        uuid teacher_id FK
        uuid start_time_slot_id FK
        smallint duration_periods
        boolean is_locked
    }
    scheduled_lesson_slots {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        uuid timetable_version_id FK
        uuid scheduled_lesson_id FK
        uuid time_slot_id FK
        smallint duration_periods
        smallint slot_offset
        uuid class_section_id FK
        uuid teacher_id FK
    }
    timetable_validations {
        uuid id PK
        uuid school_id FK
        uuid timetable_version_id FK
        bigint validated_content_revision
        bigint validated_config_revision
        varchar validator_version
        varchar validation_trigger
        boolean is_valid
        integer hard_violation_count
    }
    timetable_publications {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        varchar timetable_scope
        uuid timetable_version_id FK
        uuid validation_record_id FK
        daterange effective_range
        varchar publication_status
        timestamptz published_at
        bigint version_lock
    }

    generation_jobs |o--o{ timetable_versions : produces
    timetable_versions |o--o{ timetable_versions : derived_from
    timetable_versions ||--o{ scheduled_lessons : contains
    scheduled_lessons ||--|{ scheduled_lesson_slots : occupies
    timetable_versions ||--o{ timetable_validations : checked_by
    timetable_versions ||--o{ timetable_publications : published_as
    timetable_validations ||--o{ timetable_publications : proves_validity
```

## 3. Keys, Cardinalities & Integrity
- **Multi-period collision safety:** A double lesson inserts `1` `scheduled_lessons` row and `2` `scheduled_lesson_slots` rows (`slot_offset = 0, 1`). Unique indexes scoped to `(school_id, timetable_version_id, time_slot_id, teacher_id|class_section_id)` block ALL overlaps while letting Candidate 1 and Candidate 2 coexist cleanly.
- **Validation bound to both revisions:** `timetable_validations` records both `validated_content_revision` AND `validated_config_revision` — any draft edit or scheduling rule change invalidates publication until revalidated or regenerated!
- **No overlapping publications:** GiST `EXCLUDE USING gist` on `(school_id, academic_year_id, timetable_scope, effective_range)` where `publication_status IN ('ACTIVE','SCHEDULED')`.
- **Delete protection:** `timetable_publications` uses `ON DELETE RESTRICT` on both `timetable_version_id` and `validation_record_id` — published history can never be accidentally wiped.

## 4. Example Data Flow
Solver saves Candidate `v1` (`CANDIDATE`) → `scheduled_lessons` + `scheduled_lesson_slots` + `timetable_validations (GENERATION, is_valid=true)` → principal publishes → `timetable_publications (ACTIVE, [2026-06-15,))` + frozen display labels (`BR-021`).

## 5. Common Interview Questions
- **Why isn't `UNIQUE(version_id, start_time_slot_id, teacher_id)` enough?** Double lesson at `P1` overlaps a single lesson at `P2`, even though `P1 != P2`. Explicit occupancy rows fix that completely.
- **Why do manual draft edits bump `content_revision`?** So a prior passing validation record can never authorize publishing modified lessons unchecked.
