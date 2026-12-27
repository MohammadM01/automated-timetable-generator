# ER Diagram: Teachers, Assignments & Scheduling Rules

**Document Status:** `PROPOSED` (Phase 3 Design)

## 1. Purpose
Documents permanent teacher identity vs. year-scoped workload policies, eligibility, unified slot preferences, teaching assignments, soft-weight rule profiles, and locked lessons.

## 2. Mermaid Diagram

```mermaid
erDiagram
    teachers {
        uuid id PK
        uuid school_id FK
        varchar teacher_code
        varchar display_name
        varchar employment_type
        uuid user_id FK
        boolean is_principal_profile
        boolean is_active
    }
    teacher_workload_policies {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        uuid teacher_id FK
        boolean teaching_enabled
        smallint max_daily_periods
        smallint max_weekly_periods
        smallint exact_weekly_target
        smallint preferred_weekly_target
        smallint max_consecutive_periods
    }
    teacher_subject_eligibilities {
        uuid id PK
        uuid school_id FK
        uuid teacher_id FK
        uuid subject_id FK
        uuid standard_id FK
    }
    teacher_slot_preferences {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        uuid teacher_id FK
        uuid time_slot_id FK
        varchar preference_type
    }
    teaching_assignments {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        uuid class_section_id FK
        uuid subject_id FK
        uuid teacher_id FK
        smallint allocated_weekly_periods
        boolean is_active
    }
    scheduling_rule_profiles {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        varchar name
        boolean is_default
        jsonb weights_jsonb
        integer profile_version
    }
    locked_lessons {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        uuid teaching_assignment_id FK
        uuid start_time_slot_id FK
        smallint duration_periods
    }

    teachers ||--o{ teacher_workload_policies : year_policy
    teachers ||--o{ teacher_subject_eligibilities : qualified_for
    teachers ||--o{ teacher_slot_preferences : prefers_or_blocks
    teachers ||--o{ teaching_assignments : assigned_to
    teaching_assignments ||--o{ locked_lessons : pins
```

## 3. Keys, Cardinalities & Integrity
- **Permanent vs. Year-Scoped:** `teachers` holds permanent identity (non-unique `display_name`, immutable UUID `id`); `teacher_workload_policies` and `teacher_slot_preferences` scope per `academic_year_id` so changing this year's cap never overwrites past years.
- **Unified slot prefs:** `UNIQUE (school_id, academic_year_id, teacher_id, time_slot_id)` prevents marking a teacher both `UNAVAILABLE` and `PREFERRED` on the same slot.
- **Composite tenant + year FKs:** `teaching_assignments` references `(school_id, academic_year_id, class_section_id)`, `(school_id, subject_id)`, and `(school_id, teacher_id)` — zero cross-tenant or cross-year mix-ups.
- **Future co-teaching path:** V1.0 stores one `teacher_id`; V1.2+ can migrate cleanly to a `teaching_assignment_teachers` join table.

## 4. Example Data Flow
Principal configures `Teacher T-01` → sets `teacher_workload_policies (max_daily=6, max_weekly=33)` → marks `UNAVAILABLE` on Mon P1 → links `teaching_assignments (V-G1, MATH, T-01, 7)` → optionally pins Tue P3 via `locked_lessons`.

## 5. Common Interview Questions
- **Why not make `teachers.display_name` unique?** Two staff members can share a name (`BR-004`). Always key on immutable UUIDs.
- **Why separate `exact_weekly_target`, `preferred_weekly_target`, and `max_weekly_periods`?** Hard upper bound vs. hard equality vs. soft preference have totally different solver semantics (`OQ-001`).
