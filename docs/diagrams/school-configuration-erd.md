# ER Diagram: School Configuration, Calendar & Academic Structure

**Document Status:** `PROPOSED` (Phase 3 Design)

## 1. Purpose
Models academic years, terms, flexible daily period/break layouts, dynamic standards, class sections (with `division_label`), subjects, standard defaults vs. complete division overrides, lesson block specs, and slot preferences.

## 2. Mermaid Diagram

```mermaid
erDiagram
    academic_years {
        uuid id PK
        uuid school_id FK
        varchar label
        date start_date
        date end_date
        varchar status
        boolean is_active
    }
    academic_terms {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        varchar name
        date start_date
        date end_date
    }
    working_day_layouts {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        smallint day_of_week
        boolean is_working_day
        smallint teaching_period_count
    }
    time_slots {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        uuid working_day_layout_id FK
        smallint sequence_no
        smallint teaching_sequence_no
        varchar slot_type
        time start_time
        time end_time
        smallint break_group_no
    }
    standards {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        varchar code
        varchar name
    }
    class_sections {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        uuid standard_id FK
        varchar division_label
        varchar display_name
        smallint student_capacity
        uuid class_teacher_id FK
    }
    class_unavailability {
        uuid id PK
        uuid school_id FK
        uuid class_section_id FK
        uuid time_slot_id FK
        varchar reason
    }
    subjects {
        uuid id PK
        uuid school_id FK
        varchar code
        varchar name
        char color_hex
        varchar category
    }
    subject_requirements {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        varchar scope_type
        uuid standard_id FK
        uuid class_section_id FK
        uuid subject_id FK
        smallint weekly_periods
        smallint daily_max_periods
    }
    lesson_block_specs {
        uuid id PK
        uuid school_id FK
        uuid subject_requirement_id FK
        smallint duration_periods
        smallint block_count
    }
    subject_slot_preferences {
        uuid id PK
        uuid school_id FK
        uuid subject_requirement_id FK
        uuid time_slot_id FK
        varchar preference_type
    }

    academic_years ||--o{ academic_terms : divides_into
    academic_years ||--o{ working_day_layouts : defines_days
    working_day_layouts ||--o{ time_slots : contains_slots
    academic_years ||--o{ standards : scopes
    standards ||--o{ class_sections : contains
    class_sections ||--o{ class_unavailability : blocks
    time_slots ||--o{ class_unavailability : referenced_by
    standards ||--o{ subject_requirements : default_for
    class_sections |o--o{ subject_requirements : overrides
    subjects ||--o{ subject_requirements : specifies
    subject_requirements ||--o{ lesson_block_specs : decomposes_into
    subject_requirements ||--o{ subject_slot_preferences : prefers
    time_slots ||--o{ subject_slot_preferences : targeted_by
```

## 3. Keys, Cardinalities & Integrity
- **Unified `subject_requirements`:** `scope_type='STANDARD'` ⇒ `class_section_id IS NULL`; `scope_type='CLASS_OVERRIDE'` ⇒ `class_section_id IS NOT NULL` (enforced by `CHECK` + composite FK ensuring class belongs to the stated `standard_id`).
- **Two partial unique indexes** prevent duplicate active defaults or duplicate active overrides.
- **Break continuity:** `time_slots.break_group_no` increments after every break/assembly, making break-crossing multi-period checks trivial and airtight.
- **No overlapping bells:** GiST `int4range` exclusion constraint prevents overlapping `start_time..end_time` on the same day.

## 4. Example Data Flow
`Standard V` creates `V-G1`, `V-G2`, `V-G3`. Default `Math = 7` (`lesson_block_specs`: `2×2`, `3×1`) applies to all three unless `V-G2` inserts a complete `CLASS_OVERRIDE` row (deleting it restores inheritance!).

## 5. Common Interview Questions
- **Why not a separate `divisions` table?** `division_label` (`G1`, `G2`, `A`) has zero independent lifecycle; keeping it on `class_sections` removes a pointless join.
- **Why can't a `CHECK` constraint validate `Σ(duration × count) == weekly_periods`?** Because PostgreSQL `CHECK` applies per row — cross-row totals must be validated transactionally (`BR-005`).
