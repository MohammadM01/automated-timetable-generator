# ER Diagram: Overall Database Overview

**Document Status:** `PROPOSED` (Phase 3 Design)

## 1. Purpose
High-level overview of the **33 proposed V1.0 tables** grouped around the tenant root (`schools`). See the 5 focused ER diagrams for full column-level detail.

## 2. Mermaid Diagram

```mermaid
erDiagram
    users ||--o{ school_memberships : holds
    schools ||--o{ school_memberships : authorizes
    schools ||--|| school_settings : configures
    schools ||--o{ school_assets : owns
    schools ||--o{ academic_years : runs
    schools ||--o{ subjects : catalogs
    schools ||--o{ teachers : employs
    schools ||--o{ audit_events : records

    academic_years ||--o{ standards : defines
    academic_years ||--o{ working_day_layouts : schedules
    standards ||--o{ class_sections : groups
    class_sections ||--o{ teaching_assignments : receives
    subjects ||--o{ teaching_assignments : assigned_in
    teachers ||--o{ teaching_assignments : delivers

    academic_years ||--o{ generation_snapshots : snapshots
    generation_snapshots ||--|{ generation_jobs : feeds
    generation_jobs ||--o{ timetable_versions : produces
    timetable_versions ||--o{ scheduled_lessons : contains
    scheduled_lessons ||--|{ scheduled_lesson_slots : occupies
    timetable_versions ||--o{ timetable_validations : validated_by
    timetable_versions ||--o{ timetable_publications : published_via
```

## 3. Relationships, Cardinalities & Integrity
- **Tenant Root:** `schools` owns every tenant-scoped entity via composite foreign keys `(school_id, id)`.
- **Global Identity:** `users` lives outside tenant scope so one account can hold multiple `school_memberships`.
- **1:1:** `schools ||--|| school_settings`.
- **1:N (Optional & Mandatory):** A `school` has `0..N` academic years/teachers/subjects initially; every `scheduled_lesson` must occupy `1..3` `scheduled_lesson_slots`; every `generation_snapshot` backs `1..N` `generation_jobs`.
- **Delete Safety:** Historical parents (`academic_years`, `teachers`, `subjects`, published `timetable_versions`) use `RESTRICT`.

## 4. Example Data Flow
`schools` → `academic_years` → `standards`/`class_sections` + `subjects` + `teachers` → `teaching_assignments` → `generation_snapshots` → `generation_jobs` → `timetable_versions` → `scheduled_lessons` + `scheduled_lesson_slots` → `timetable_validations` → `timetable_publications`.

## 5. Common Interview Questions
- **Why composite `(school_id, id)` FKs?** Guarantees at the DB engine level that School A can never reference School B's rows.
- **Why `scheduled_lesson_slots` alongside `scheduled_lessons`?** Enforces zero collisions across **all** periods of double/triple lessons using simple B-tree `UNIQUE` constraints scoped by `timetable_version_id`.

## Detailed ER Diagrams
[Identity & Tenancy](identity-and-tenancy-erd.md) | [School Config](school-configuration-erd.md) | [Teaching Assignments](teaching-assignment-erd.md) | [Scheduling & Jobs](scheduling-and-jobs-erd.md) | [Timetable Versioning](timetable-versioning-erd.md)
