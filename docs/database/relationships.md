# Database Relationships & Integrity Matrix — iSM Timetables

**Document Status:** `PROPOSED` (Refined Phase 3.1)

---

## 1. Composite Key Strategy

- Every tenant-owned parent exposes **`UNIQUE (school_id, id)`** (`ADR-0008`).
- Year-scoped parents additionally expose **`UNIQUE (school_id, academic_year_id, id)`**.
- **Important distinction:** Composite FKs prevent **structural data corruption** (cross-school or cross-year links inside PostgreSQL), **NOT** authorization by themselves. Server-derived `TenantContext` + membership checks remain mandatory (`BR-002`).

---

## 2. Complete Relationship Integrity Matrix (`Review H`)

| Child Table | Referenced Parent | Tenant Key | Year Key | Referenced Unique Key | FK Match / Strategy | Delete Behavior | Cross-Tenant? | Cross-Year? |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| `school_settings` | `schools` | `school_id` | — | `(id)` | Simple PK=FK | `CASCADE` | Blocked | N/A |
| `school_assets` | `schools` | `school_id` | — | `(id)` | Simple FK | `CASCADE` | Blocked | N/A |
| `school_memberships` | `users` | *(global)* | — | `(id)` | Global FK *(intentional)* | `RESTRICT` | Global user | N/A |
| `school_memberships` | `schools` | `school_id` | — | `(id)` | Simple FK | `RESTRICT` | Blocked | N/A |
| `school_memberships` | `teachers` *(opt)* | `school_id` | — | `(school_id, id)` | Composite (`MATCH SIMPLE` + nullable `teacher_id`) | `SET NULL` | Blocked | N/A |
| `password_reset_tokens` | `users` | *(global)* | — | `(id)` | Global FK *(intentional)* | `CASCADE` | Global user | N/A |
| `audit_events` | `schools` *(opt)* | `school_id` | — | `(id)` | Nullable for `AUTH_%` only (`CHECK`) | `RESTRICT` | Scoped if non-null | N/A |
| `academic_years` | `schools` | `school_id` | — | `(id)` | Simple FK | `RESTRICT` | Blocked | N/A |
| `academic_terms` | `academic_years` | `school_id` | `academic_year_id` | `(school_id, id)` | Composite | `RESTRICT` | Blocked | Blocked |
| `working_day_layouts` | `academic_years` | `school_id` | `academic_year_id` | `(school_id, id)` | Composite | `CASCADE` | Blocked | Blocked |
| `time_slots` | `working_day_layouts` | `school_id` | `academic_year_id` | `(school_id, academic_year_id, id)` | Composite | `RESTRICT` | Blocked | Blocked |
| `standards` | `academic_years` | `school_id` | `academic_year_id` | `(school_id, id)` | Composite | `RESTRICT` | Blocked | Blocked |
| `class_sections` | `standards` | `school_id` | `academic_year_id` | `(school_id, academic_year_id, id)` | Composite | `RESTRICT` | Blocked | Blocked |
| `class_sections` | `teachers` *(opt)* | `school_id` | — | `(school_id, id)` | Composite (`class_teacher_id` nullable) | `SET NULL` | Blocked | Cross-year staff *(intentional)* |
| `class_unavailability` | `class_sections`, `time_slots` | `school_id` | `academic_year_id` | `(school_id, academic_year_id, id)` | Composite | `CASCADE` | Blocked | Blocked |
| `subjects` | `schools` | `school_id` | — | `(id)` | Simple FK | `RESTRICT` | Blocked | N/A |
| `subject_requirements` | `standards` | `school_id` | `academic_year_id` | `(school_id, academic_year_id, id)` | Composite | `RESTRICT` | Blocked | Blocked |
| `subject_requirements` | `class_sections` *(opt)* | `school_id` | `academic_year_id` | `(school_id, academic_year_id, standard_id, id)` | Composite (`MATCH SIMPLE` + XOR `CHECK`) | `CASCADE` | Blocked | Blocked |
| `subject_requirements` | `subjects` | `school_id` | — | `(school_id, id)` | Composite | `RESTRICT` | Blocked | Catalog *(intentional)* |
| `lesson_block_specs` | `subject_requirements` | `school_id` | — | `(school_id, id)` | Composite | `CASCADE` | Blocked | Inherits parent |
| `subject_slot_preferences` | `subject_requirements`, `time_slots` | `school_id` | `academic_year_id` | `(school_id, academic_year_id, id)` | Composite | `CASCADE` | Blocked | Blocked |
| `teachers` | `schools` | `school_id` | — | `(id)` | Simple FK | `RESTRICT` | Blocked | N/A |
| `teachers` | `users` *(opt)* | *(global)* | — | `(id)` | Global optional login *(intentional)* | `SET NULL` | Optional global | N/A |
| `teacher_workload_policies` | `teachers`, `academic_years` | `school_id` | `academic_year_id` | `(school_id, id)` | Composite | `RESTRICT` | Blocked | Blocked |
| `teacher_subject_eligibilities` | `teachers`, `subjects` | `school_id` | — | `(school_id, id)` | Composite | `CASCADE`/`RESTRICT` | Blocked | Catalog *(intentional)* |
| `teacher_subject_eligibilities` | `standards` *(opt)* | `school_id` | `academic_year_id` | `(school_id, academic_year_id, id)` | Composite (`MATCH SIMPLE` + XOR `CHECK`) | `CASCADE` | Blocked | Blocked when set |
| `teacher_slot_preferences` | `teachers`, `time_slots` | `school_id` | `academic_year_id` | `(school_id, id)` / `(school_id, academic_year_id, id)` | Composite | `CASCADE` | Blocked | Blocked |
| `teaching_assignments` | `class_sections`, `subjects`, `teachers` | `school_id` | `academic_year_id` | Year-scoped on class; tenant-scoped on subj/teacher | Composite | `RESTRICT` | Blocked | Blocked |
| `scheduling_rule_profiles` | `academic_years` | `school_id` | `academic_year_id` | `(school_id, id)` | Composite | `RESTRICT` | Blocked | Blocked |
| `locked_lessons` | `teaching_assignments`, `time_slots` | `school_id` | `academic_year_id` | `(school_id, academic_year_id, id)` | Composite | `CASCADE` | Blocked | Blocked |
| `generation_snapshots` | `academic_years`, `rule_profiles` *(+ opt term)* | `school_id` | `academic_year_id` | Composite keys | Composite | `RESTRICT` | Blocked | Blocked |
| `generation_jobs` | `generation_snapshots` | `school_id` | `academic_year_id` | `(school_id, academic_year_id, id)` | Composite | `RESTRICT` | Blocked | Blocked |
| `generation_job_attempts` | `generation_jobs` | `school_id` | — | `(school_id, id)` | Composite | `CASCADE` | Blocked | Inherits job |
| `timetable_versions` | `academic_years`, opt `job`, `snapshot`, `base_version` | `school_id` | `academic_year_id` | Composite keys | Composite | `RESTRICT` / `SET NULL` | Blocked | Blocked (year) |
| `scheduled_lessons` | `timetable_versions`, `teaching_assignments`, `time_slots` | `school_id` | `academic_year_id` | Composite keys | Composite | `CASCADE` / `RESTRICT` | Blocked | Blocked |
| `scheduled_lesson_slots` | `scheduled_lessons`, `time_slots` | `school_id` | `academic_year_id` | `(school_id, academic_year_id, timetable_version_id, id, class_section_id, teacher_id, duration_periods)` | **7-column Composite FK** | `CASCADE` / `RESTRICT` | Blocked | Blocked |
| `timetable_validations` | `timetable_versions` | `school_id` | — | `(school_id, id)` | Composite | `CASCADE` | Blocked | Inherits version |
| `timetable_publications` | `timetable_versions`, `timetable_validations` | `school_id` | `academic_year_id` | `(school_id, academic_year_id, id)` & `(school_id, timetable_version_id, id)` | Composite | `RESTRICT` | Blocked | Blocked |

*(Intentional global/cross-year references: `users` is global for multi-school support; `teachers` & `subjects` are permanent school-wide catalog entities reused across academic years.)*

---

## Related Documentation
- [Data Dictionary](data-dictionary.md)
- [Constraints & Integrity](constraints-and-integrity.md)
- [Tenant Isolation & RLS](tenant-isolation.md)
