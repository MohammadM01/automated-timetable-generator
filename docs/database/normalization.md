# Normalization & Controlled Denormalization — iSM Timetables

**Document Status:** `PROPOSED` (Phase 3 Design)

---

## 1. Why One Wide Timetable Table Fails (Anomalies)

Suppose someone tried storing everything in a single unnormalized table:
`school_timetable(school_name, std_name, div_name, subj_name, weekly_req, teacher_name, teacher_max_daily, mon_p1, mon_p2, ...)`

- **Insertion Anomaly:** Cannot add a newly hired teacher `T-45` or new subject `Robotics` until they are scheduled into at least one lesson slot!
- **Update Anomaly:** If `Standard V Math` changes from `6` to `7` periods, or Teacher `R. Patel` updates `max_daily_periods`, you must update dozens/hundreds of duplicated rows — missing one corrupts data.
- **Deletion Anomaly:** Clearing all lessons for `VIII-G4` deletes the only record that `VIII-G4` or its assigned subject even existed!

---

## 2. Step-by-Step Normalization Walkthrough (Synthetic Example)

### Unnormalized Form (UNF) — Repeating Groups
| Class | Teacher | Subjects & Periods |
| --- | --- | --- |
| `V-G1` | `A. Sharma` | `Math (7: 2x2, 3x1), Science (5: 1x2, 3x1)` |

*(Violates 1NF: comma-separated repeating lists and packed block strings.)*

### First Normal Form (1NF) — Atomic Values
Each cell holds one atomic value; no repeating groups (`mon_p1..sat_p9` columns eliminated):

| Class | Std | Subj Code | Subj Name | Weekly Req | Teacher ID | Teacher Name | Max Daily | Block Dur | Block Count |
| --- | --- | --- | --- | ---: | --- | --- | ---: | ---: | ---: |
| `V-G1` | `V` | `MATH` | `Mathematics` | `7` | `T-101` | `A. Sharma` | `6` | `2` | `2` |
| `V-G1` | `V` | `MATH` | `Mathematics` | `7` | `T-101` | `A. Sharma` | `6` | `1` | `3` |

*(Composite candidate key here: `(Class, Subj Code, Block Dur)`. Notice **partial dependencies**!)*

### Second Normal Form (2NF) — Remove Partial Dependencies
- `Block Count` depends on `(Class, Subj Code, Block Dur)` → **`lesson_block_specs`**.
- `Weekly Req` depends on `(Class/Std, Subj Code)` — **not** on `Block Dur`! → **`subject_requirements`**.
- `Subj Name` depends only on `Subj Code` → **`subjects`**.
- `Teacher Name`, `Max Daily` depend only on `Teacher ID` → **`teachers`** / **`teacher_workload_policies`**.
- `Std` depends on `Class` → **`class_sections`** referencing **`standards`**.

### Third Normal Form (3NF) — Remove Transitive Dependencies
- `Teacher → Max Daily` is separated by **academic year** (`teacher_workload_policies`) so last year's limits aren't overwritten when this year's policy changes.
- `Class Section → Standard → Academic Year` follows strict transitive-free FKs (composite keys enforce year/tenant consistency rather than duplicating mutable display names across live tables!).

### Boyce-Codd Normal Form (BCNF) Check
In every live configuration table, **every non-trivial functional dependency has a superkey on the left-hand side**:
- `schools`: `id → (name, timezone, scheduling_config_revision, ...)`
- `subjects`: `(school_id, code) → id` and `id → (school_id, code, name, color_hex, ...)`
- `lesson_block_specs`: `(school_id, subject_requirement_id, duration_periods) → block_count`
- `teacher_slot_preferences`: `(school_id, academic_year_id, teacher_id, time_slot_id) → preference_type`

---

## 3. Justified, Intentional Denormalization

Strict 3NF/BCNF applies to **mutable live configuration**. We deliberately denormalize in **exactly four bounded places**, each solving a concrete correctness or history problem:

| Denormalized Location | What Is Duplicated | Why It Is Justified | Consistency / Trade-Off |
| --- | --- | --- | --- |
| **`generation_snapshots.input_payload_jsonb`** | Frozen copy of live school config at job creation | Eliminates torn reads during async solves & preserves exact auditability (`ADR-0006`). | Immutable forever — zero update drift! Modest storage (`~175 KB` raw/job). |
| **`timetable_versions.historical_labels_jsonb` + `scheduled_lessons.historical_*_name`** | Teacher/subject/class display names frozen at publish | Prevents live renames from rewriting past official PDF/Excel exports (`BR-021`, `OQ-014`). | Written once when published; live drafts/revisions keep live IDs. |
| **`scheduled_lesson_slots` (`class_section_id`, `teacher_id`, `timetable_version_id`)** | Copied from parent `scheduled_lessons` | Lets PostgreSQL enforce **collision prevention natively via `UNIQUE` indexes** across multi-period blocks without slow triggers. | Both tables written atomically inside one transaction; read-fast, zero trigger overhead. |
| **`timetable_versions.quality_penalty_total` & `quality_breakdown_jsonb`** | Precomputed soft-constraint score breakdown | Avoids recomputing thousands of penalty terms on every candidate list load. | Recomputed whenever content changes or candidate revalidates. |

*(We explicitly **reject** arbitrary denormalization like copying mutable teacher names into `teaching_assignments` or caching the whole live app inside JSONB.)*

---

## Related Documentation
- [Database Design Overview](../04-database-design.md)
- [Data Dictionary](data-dictionary.md)
- [Constraints & Integrity](constraints-and-integrity.md)
