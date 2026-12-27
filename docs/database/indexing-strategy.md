# Indexing Strategy & Query Performance — iSM Timetables

**Document Status:** `PROPOSED` (Phase 3 Design — Zero `EXPLAIN ANALYZE` Plans or Benchmarks Executed Yet)

---

## 1. Indexing Principles

1. **Tenant-first composite keys:** Lead indexes on tenant-scoped tables with `school_id` (and `academic_year_id` when queries always filter by year).
2. **Leftmost-prefix awareness:** An index on `(school_id, academic_year_id, teacher_id)` serves queries on `(school_id)` and `(school_id, academic_year_id)`, avoiding duplicate prefix indexes.
3. **Partial indexes for hot subsets:** Index only active jobs (`QUEUED`/`RUNNING`) or active publications (`ACTIVE`/`SCHEDULED`) to keep hot indexes tiny.
4. **Index referencing FK columns explicitly:** PostgreSQL does **not** auto-index foreign-key child columns; missing FK indexes slow `DELETE`/`UPDATE` checks and joins.
5. **Avoid over-indexing:** Every extra index slows writes (`INSERT`/`UPDATE`/`DELETE`), bloats disk/WAL, and uses shared buffers. Do **not** blindly index every column.
6. **Future Verification:** Run `EXPLAIN (ANALYZE, BUFFERS)` against realistic synthetic datasets (Medium 22C/44T & Large 60C/120T, plus 100-school seed) before claiming index effectiveness.

---

## 2. Critical Application Query Catalog (`19` Queries)

| # | Query Purpose | Filter Columns | Sort Columns | Frequency | Recommended Index (Columns / Type) | Selectivity & Write Trade-Off |
| ---: | --- | --- | --- | --- | --- | --- |
| 1 | Principal login lookup | `lower(email)` | — | Auth (low–med) | `UNIQUE B-tree (lower(email))` on `users` | Unique; tiny write cost |
| 2 | Active school membership | `user_id`, `is_active` | — | **Every request** (if DB-checked) | `B-tree (user_id) WHERE is_active = true` on `school_memberships` | High selectivity (1–few rows) |
| 3 | Teachers by school | `school_id`, `is_active` | `display_name` | High (setup/views) | `B-tree (school_id, is_active, display_name)` on `teachers` | Covers school staff list cleanly |
| 4 | Class sections by academic year | `school_id`, `academic_year_id`, `is_active` | `standard_id`, `division_label` | High | `B-tree (school_id, academic_year_id, is_active, standard_id, division_label)` on `class_sections` | 22–60 rows/school |
| 5 | Effective subject requirements | `school_id`, `academic_year_id`, `standard_id` / `class_section_id`, `is_active` | — | Med–High | Partial `UNIQUE` indexes `uq_sr_standard`, `uq_sr_override` on `subject_requirements` | Directly serves inheritance lookup |
| 6 | Teaching assignments by teacher | `school_id`, `academic_year_id`, `teacher_id`, `is_active` | — | High (reconcile) | `B-tree (school_id, academic_year_id, teacher_id) WHERE is_active = true` on `teaching_assignments` | Small fan-out per teacher |
| 7 | Teaching assignments by class | `school_id`, `academic_year_id`, `class_section_id`, `is_active` | — | High (reconcile) | `B-tree (school_id, academic_year_id, class_section_id) WHERE is_active = true` on `teaching_assignments` | ~12 rows/class |
| 8 | Teacher availability matrix | `school_id`, `academic_year_id`, `teacher_id` | `time_slot_id` | Med (UI/snapshot) | `UNIQUE B-tree (school_id, academic_year_id, teacher_id, time_slot_id)` on `teacher_slot_preferences` | Reuses constraint index! |
| 9 | Snapshot retrieval (worker) | `school_id`, `id` | — | Low (1/solve) | PK `id` + `UNIQUE (school_id, id)` on `generation_snapshots` | Point lookup (single TOASTed JSONB) |
| 10 | Claim queued generation jobs | `status = 'QUEUED'` | `priority DESC, created_at ASC` | Continuous poll (low qps) | Partial `B-tree (priority DESC, created_at ASC) WHERE status = 'QUEUED'` on `generation_jobs` | **Tiny hot index** — completed jobs fall out automatically! |
| 11 | Find expired worker leases | `status IN ('RUNNING','CANCEL_REQUESTED')`, `lease_expires_at < NOW()` | — | Periodic sweeper | Partial `B-tree (lease_expires_at) WHERE status IN ('RUNNING','CANCEL_REQUESTED')` on `generation_jobs` | Tiny hot index |
| 12 | Generation job status / list | `school_id`, `created_at` (or PK `id`) | `created_at DESC` | Polling (med) | `B-tree (school_id, created_at DESC)` on `generation_jobs` | Covers recent-jobs panel |
| 13 | Timetable candidates by job | `school_id`, `generation_job_id` | `candidate_rank ASC` | Med | `B-tree (school_id, generation_job_id, candidate_rank)` on `timetable_versions` | Few rows (1–5) |
| 14 | Published timetable by school & date | `school_id`, `academic_year_id`, `timetable_scope`, `effective_range @> :date`, `publication_status IN ('ACTIVE','SCHEDULED')` | — | **Very High** | **GiST** `ex_pub_no_overlap` on `timetable_publications` | Reuses exclusion index! |
| 15 | Individual teacher timetable | `school_id`, `timetable_version_id`, `teacher_id` | `time_slot_id` | **Very High** | `UNIQUE (school_id, timetable_version_id, time_slot_id, teacher_id)` + `B-tree (school_id, timetable_version_id, teacher_id, time_slot_id)` on `scheduled_lesson_slots` | Exact teacher-week scan (`~25–35` rows) |
| 16 | Individual class timetable | `school_id`, `timetable_version_id`, `class_section_id` | `time_slot_id` | **Very High** | `B-tree (school_id, timetable_version_id, class_section_id, time_slot_id)` on `scheduled_lesson_slots` | Exact class-week scan (`~50` rows) |
| 17 | Combined school master timetable | `school_id`, `timetable_version_id` | `time_slot_id` | High (views/export) | Leading prefix of `uq_sls_class_slot` (`school_id`, `timetable_version_id`, `time_slot_id`, `class_section_id`) | Sequential ~`1,096` rows (index-only potential) |
| 18 | Historical version lookup | `school_id`, `academic_year_id`, `version_kind` | `created_at DESC` | Low–Med | `B-tree (school_id, academic_year_id, created_at DESC)` on `timetable_versions` | Clean paginated history |
| 19 | Audit log retrieval | `school_id`, `occurred_at` (optional `entity_type, entity_id`) | `occurred_at DESC` | Low (admin/security) | `B-tree (school_id, occurred_at DESC)` on `audit_events` + optional `(school_id, entity_type, entity_id, occurred_at DESC)` | Append-only; monitor size over time |

---

## 3. PostgreSQL Index Types Used

- **B-tree (Default):** Point lookups, range queries, sorting, uniqueness.
- **Composite B-tree:** Matches exact multi-column equality/range predicates using leftmost-column order.
- **Partial Index (`WHERE ...`):** Shrinks queue/active/override indexes to only live relevant rows.
- **Covering Index (`INCLUDE`):** Consider `INCLUDE (scheduled_lesson_id)` on teacher/class timetable indexes later **only** if `EXPLAIN ANALYZE` shows heap fetches matter.
- **GiST (`btree_gist`):** Required for `daterange` publication overlap exclusion and `int4range` bell-time overlap exclusion.
- **No GIN on `JSONB` yet:** Snapshots and rule weights are fetched by PK/FK, never queried deeply inside JSON keys — avoid unnecessary GIN write overhead!

---

## 4. Verification Plan (Future Implementation Phase)
1. Seed synthetic database (`100` medium schools + `20` versions/school ≈ `2.2M` `scheduled_lesson_slots` rows).
2. Run `EXPLAIN (ANALYZE, BUFFERS)` on Queries #1–#19.
3. Verify zero unexpected sequential scans on multi-tenant tables and confirm `SKIP LOCKED` uses the partial `QUEUED` index.
4. Inspect `pg_stat_user_indexes` for unused/redundant indexes before production launch.

---

## Related Documentation
- [Data Dictionary](data-dictionary.md)
- [Constraints & Integrity](constraints-and-integrity.md)
- [Capacity Estimation](../02-capacity-estimation.md)
