# Database Constraints, Occupancy & Integrity — iSM Timetables

**Document Status:** `PROPOSED` (Refined Phase 3.1 — Illustrative SQL Only; Zero Executable Migrations Created)

---

## 1. Enforcement Layer Classification

Every invariant is classified honestly by its actual enforcement layer — **never** claiming database enforcement for application-only checks:

| Invariant | Enforcement Layer | Exact Mechanism |
| --- | --- | --- |
| Row value ranges (`> 0`, `>= 0`, `start_time < end_time`, `slot_offset >= 0`) | **Database constraint** | PostgreSQL `CHECK` |
| Legal `generation_jobs` `(status, outcome, stop_reason, failure_reason, lease/timestamps)` (`BR-022`) | **Database constraint** | PostgreSQL `CHECK` (explicit `IS NULL` / `IS NOT NULL` guards) |
| Tenant & academic-year referential integrity | **Database constraint** | Composite FKs `(school_id, ref_id)` & `(school_id, academic_year_id, ref_id)` |
| Occupancy matches parent lesson (`school`, `year`, `version`, `class`, `teacher`, `duration`) | **Database constraint** | Composite FK from `scheduled_lesson_slots` → `scheduled_lessons` |
| No invalid/duplicate `slot_offset` (`0 <= offset < duration`) | **Database constraint** | `CHECK (slot_offset >= 0 AND slot_offset < duration_periods)` + `UNIQUE (school_id, scheduled_lesson_id, slot_offset)` |
| Zero teacher/class collisions per version across multi-period blocks | **Database constraint** | `UNIQUE` on `scheduled_lesson_slots` scoped by `timetable_version_id` |
| Non-overlapping bell periods & publication `daterange`s | **Database constraint** | PostgreSQL `EXCLUDE USING gist` (`btree_gist`) |
| One active job per school | **Database constraint** | Partial `UNIQUE` index on `generation_jobs` |
| Immutable `generation_snapshots` | **Combination** (`DB privileges` + `DB trigger` + `App`) | `INSERT`/`SELECT`-only `app_role` + `BEFORE UPDATE OR DELETE` trigger + immutable Java DTOs |
| **Exact occupancy count** (`COUNT(*) == duration`), same-day, `break_group_no`, contiguous `teaching_sequence_no`, `slot_type = 'TEACHING'` | **Combination** (`Transactional app` + `Independent validator`) | Atomic lesson write TX + pure-Java validator (`timetable_validations`) + pre-publish gate |
| Block sum (`Σ duration × count == weekly_periods`, `BR-005`) | **Transactional application logic** | Aggregate check inside save TX + pre-generation validator |
| Assignment sum reconciliation (`BR-006`) & write-skew protection | **Combination** (`Transactional locking` + `Pre-gen validator`) | `FOR UPDATE` on `class_sections` (and sorted `teachers`) + reconciliation check |
| Tenant authorization (`schoolId` ownership) | **Authorization control** *(+ DB composite FKs as safety net)* | Server-derived `TenantContext` from active `school_memberships` (`BR-002`) |

---

## 2. Review A — Occupancy Parent Consistency (`scheduled_lessons` ↔ `scheduled_lesson_slots`)

**Gap Fixed:** A foreign key referencing only `scheduled_lesson_id` could allow an occupancy row belonging to `Version V2, Class IX-G2, Teacher T2` to point to a lesson in `Version V1, Class V-G1, Teacher T1`!

**Proposed Fix (Zero Extra Tables):** Both tables carry `academic_year_id` and `duration_periods` (matching the parent lesson), enforcing exact agreement inside PostgreSQL:

```sql
-- Parent: scheduled_lessons exposes composite unique key covering ALL copied columns
ALTER TABLE scheduled_lessons
  ADD CONSTRAINT uq_sl_parent_identity UNIQUE (
    school_id,
    academic_year_id,
    timetable_version_id,
    id,
    class_section_id,
    teacher_id,
    duration_periods
  );

-- Child: scheduled_lesson_slots CANNOT disagree on ANY parent property!
ALTER TABLE scheduled_lesson_slots
  ADD CONSTRAINT fk_sls_parent_lesson FOREIGN KEY (
    school_id,
    academic_year_id,
    timetable_version_id,
    scheduled_lesson_id,
    class_section_id,
    teacher_id,
    duration_periods
  ) REFERENCES scheduled_lessons (
    school_id,
    academic_year_id,
    timetable_version_id,
    id,
    class_section_id,
    teacher_id,
    duration_periods
  ) ON DELETE CASCADE,
  ADD CONSTRAINT fk_sls_time_slot FOREIGN KEY (
    school_id,
    academic_year_id,
    time_slot_id
  ) REFERENCES time_slots (school_id, academic_year_id, id) ON DELETE RESTRICT;
```

- **PostgreSQL directly rejects:** wrong `school_id`, wrong `academic_year_id`, wrong `timetable_version_id`, wrong `class_section_id`, wrong `teacher_id`, wrong `duration_periods`, or a `time_slot_id` from another school/year!
- **Future Co-Teaching (V1.2+):** Drop `teacher_id` from the composite FK (and `uq_sls_teacher_slot`) and move teacher occupancy into `scheduled_lesson_slot_teachers`, keeping `(school_id, academic_year_id, timetable_version_id, scheduled_lesson_id, class_section_id, duration_periods)` locked tight!

---

## 3. Review B — Complete Lesson Block Occupancy

```sql
ALTER TABLE scheduled_lesson_slots
  ADD CONSTRAINT ck_sls_offset_bounds
    CHECK (slot_offset >= 0 AND slot_offset < duration_periods),
  ADD CONSTRAINT uq_sls_lesson_offset
    UNIQUE (school_id, scheduled_lesson_id, slot_offset),
  ADD CONSTRAINT uq_sls_class_slot
    UNIQUE (school_id, timetable_version_id, time_slot_id, class_section_id),
  ADD CONSTRAINT uq_sls_teacher_slot
    UNIQUE (school_id, timetable_version_id, time_slot_id, teacher_id);
```

### Coverage of All 10 Invalid Scenarios

| # | Invalid Scenario | Rejected By | Mechanism |
| ---: | --- | --- | --- |
| 1 | Duration `2` with only `1` occupancy row | **App TX + Independent Validator** *(blocks publish)* | Exact count check `COUNT(*) == duration_periods` |
| 2 | Duration `2` with `3` occupancy rows | **Database constraint** | `ck_sls_offset_bounds` (`0 <= offset < 2`) + `uq_sls_lesson_offset` allow at most `{0, 1}`! |
| 3 | Duplicate occupancy offsets (`0, 0`) | **Database constraint** | `uq_sls_lesson_offset` |
| 4 | Occupancy offsets `0` and `2` (for duration `2`) | **Database constraint** | `ck_sls_offset_bounds` rejects `offset = 2`! |
| 5 | Two slots on different days | **App TX + Independent Validator** | Requires identical `working_day_layout_id` across offsets |
| 6 | Block crossing a break | **App TX + Independent Validator** | Requires identical `break_group_no` across offsets |
| 7 | Block crossing academic years | **Database constraint** | `fk_sls_time_slot` includes `academic_year_id` |
| 8 | Slot from another school | **Database constraint** | `fk_sls_time_slot` includes `school_id` |
| 9 | Slot from another timetable version | **Database constraint** | `fk_sls_parent_lesson` includes `timetable_version_id` |
| 10 | Non-contiguous teaching slots (e.g., P1 & P3) or non-`TEACHING` slot | **App TX + Independent Validator** | Requires `slot_type = 'TEACHING'` & `teaching_sequence_no[i] = teaching_sequence_no[0] + i` |

**Baseline Choice — Transactional Service + Independent Validator vs. Deferred `CONSTRAINT TRIGGER`:**  
Ordinary row-level `CHECK` cannot count sibling rows. A deferred PostgreSQL `CONSTRAINT TRIGGER` adds complex PL/pgSQL debugging and opaque commit-time failures. Because **all** writes in V1.0 flow strictly through our Spring Boot service + Independent Validator (and `timetable_publications` requires a passing `timetable_validations` row!), we select **transactional atomic writes + Independent Validator pre-publish gate** as the practical baseline. Revisit deferred triggers only if direct untrusted SQL writers are ever introduced.

---

## 4. Review C — PostgreSQL NULL Semantics & Unique/FK Corrections

*(Verified against official PostgreSQL 15+ documentation: default `UNIQUE` treats `NULL`s as distinct; `UNIQUE NULLS NOT DISTINCT` treats `NULL`s equal; default FK `MATCH SIMPLE` skips check if **any** column is `NULL`; `MATCH FULL` skips only if **all** referencing columns are `NULL`.)*

| Table / Constraint | Confirmed NULL Pitfall | Fix Applied |
| --- | --- | --- |
| `teacher_subject_eligibilities` (`standard_id`, `academic_year_id`) | Default `UNIQUE` allows unlimited duplicate rows with `standard_id IS NULL`! Partial NULL `(year=2026, standard=NULL)` bypasses `MATCH SIMPLE` FK! | Add XOR `CHECK ((standard_id IS NULL AND academic_year_id IS NULL) OR (standard_id IS NOT NULL AND academic_year_id IS NOT NULL))`, **`MATCH FULL`** on optional composite FK `(school_id, academic_year_id, standard_id)` *(Wait: `school_id` is NOT NULL, so use `MATCH SIMPLE` on `(school_id, year, std)` + the XOR `CHECK` so all-null `(year, std)` works cleanly!)*, AND **`UNIQUE NULLS NOT DISTINCT (school_id, teacher_id, subject_id, academic_year_id, standard_id)`** (PostgreSQL 15+). |
| `subject_requirements` (`class_section_id`) | `MATCH FULL` on `(school_id, academic_year_id, standard_id, class_section_id)` would **reject** valid `STANDARD` rows where `class_section_id IS NULL`! | Keep **mandatory** FK `(school_id, academic_year_id, standard_id) -> standards`, **optional** `MATCH SIMPLE` FK `(school_id, academic_year_id, standard_id, class_section_id) -> class_sections`, explicit XOR `CHECK`, and two partial unique indexes (`uq_sr_standard`, `uq_sr_override`). |
| `teachers` (`user_id`, `teacher_code`) | Multiple `NULL`s allowed safely; duplicate non-nulls must fail. | Partial unique indexes `WHERE user_id IS NOT NULL` and `WHERE teacher_code IS NOT NULL`. |
| `generation_jobs` (`outcome`, `stop_reason`, `failure_reason`, leases, timestamps) | Previous `CHECK` left `stop_reason`, `lease_owner`, `lease_expires_at`, `started_at`, `completed_at`, `cancel_requested_at` unguarded against bogus `NULL`/non-`NULL` mixes! | Expanded explicit `BR-022` `CHECK` below guarding **every** nullable state column. |
| `timetable_publications` (`academic_term_id`) | Nullable `academic_term_id` in GiST exclusion could let whole-year & term rows overlap ambiguously. | In V1.0, lock `timetable_scope = 'WHOLE_SCHOOL'` (`academic_term_id` metadata only, excluded from GiST scope key — GiST enforces non-overlap strictly on `(school_id, academic_year_id, timetable_scope, effective_range)`!). |
| `audit_events` (`school_id`) | Nullable `school_id` could accidentally hide bugs on tenant events. | Add `CHECK (school_id IS NOT NULL OR action LIKE 'AUTH_%')`. |

### Tightened `generation_jobs` `CHECK` (`BR-022` + Lease/Timestamp Guards)

```sql
-- Illustrative DB-level enforcement (PostgreSQL)
CHECK (
  (status = 'QUEUED'
     AND outcome IS NULL AND stop_reason IS NULL AND failure_reason IS NULL
     AND lease_owner IS NULL AND lease_expires_at IS NULL
     AND cancel_requested_at IS NULL AND completed_at IS NULL)
  OR
  (status = 'RUNNING'
     AND outcome IS NULL AND stop_reason IS NULL AND failure_reason IS NULL
     AND attempt_no >= 1 AND fencing_token >= 1
     AND lease_owner IS NOT NULL AND lease_expires_at IS NOT NULL
     AND started_at IS NOT NULL AND completed_at IS NULL AND cancel_requested_at IS NULL)
  OR
  (status = 'CANCEL_REQUESTED'
     AND outcome IS NULL AND stop_reason IS NULL AND failure_reason IS NULL
     AND attempt_no >= 1 AND fencing_token >= 1
     AND lease_owner IS NOT NULL AND lease_expires_at IS NOT NULL
     AND started_at IS NOT NULL AND cancel_requested_at IS NOT NULL AND completed_at IS NULL)
  OR
  (status = 'CANCELLED'
     AND outcome = 'USER_CANCELLED' AND failure_reason IS NULL
     AND (stop_reason IS NULL OR stop_reason = 'CANCEL_SIGNALLED')
     AND lease_owner IS NULL AND lease_expires_at IS NULL AND completed_at IS NOT NULL)
  OR
  (status = 'SUCCEEDED'
     AND outcome IN ('OPTIMAL', 'FEASIBLE')
     AND stop_reason = 'NATURAL_COMPLETION' AND failure_reason IS NULL
     AND lease_owner IS NULL AND lease_expires_at IS NULL AND started_at IS NOT NULL AND completed_at IS NOT NULL)
  OR
  (status = 'SUCCEEDED'
     AND outcome = 'TIMED_OUT_WITH_INCUMBENT'
     AND stop_reason = 'TIME_LIMIT_REACHED' AND failure_reason = 'TIME_LIMIT_REACHED'
     AND lease_owner IS NULL AND lease_expires_at IS NULL AND started_at IS NOT NULL AND completed_at IS NOT NULL)
  OR
  (status = 'FAILED'
     AND outcome = 'TIMED_OUT_NO_SOLUTION'
     AND stop_reason = 'TIME_LIMIT_REACHED' AND failure_reason = 'TIME_LIMIT_REACHED'
     AND lease_owner IS NULL AND lease_expires_at IS NULL AND started_at IS NOT NULL AND completed_at IS NOT NULL)
  OR
  (status = 'FAILED'
     AND outcome = 'INFEASIBLE'
     AND stop_reason = 'NATURAL_COMPLETION' AND failure_reason = 'UNSAT_PROVEN'
     AND lease_owner IS NULL AND lease_expires_at IS NULL AND started_at IS NOT NULL AND completed_at IS NOT NULL)
  OR
  (status = 'FAILED'
     AND outcome = 'SOLVER_ERROR'
     AND stop_reason = 'ERROR' AND failure_reason IN ('MODEL_INVALID', 'INDEPENDENT_VALIDATION_FAILED')
     AND lease_owner IS NULL AND lease_expires_at IS NULL AND started_at IS NOT NULL AND completed_at IS NOT NULL)
  OR
  (status = 'FAILED'
     AND outcome = 'EXECUTION_FAILURE'
     AND stop_reason = 'ERROR' AND failure_reason IN ('INFRA_ERROR', 'WORKER_INTERRUPTED', 'LEASE_EXPIRED')
     AND lease_owner IS NULL AND lease_expires_at IS NULL AND completed_at IS NOT NULL)
)
```

*(Note: `QUEUED` retry retains `attempt_no >= 1` while clearing `lease_owner`/`lease_expires_at`/`outcome`/`failure_reason`; prior attempt failures stay intact inside `generation_job_attempts`!)*

---

## 5. Publication & Bell-Time GiST Exclusion Constraints

```sql
-- Publication non-overlap (V1.0 school-wide scope; CANCELLED & SUPERSEDED excluded so they NEVER block future dates!)
ALTER TABLE timetable_publications
  ADD CONSTRAINT ex_pub_no_overlap
  EXCLUDE USING gist (
    school_id WITH =,
    academic_year_id WITH =,
    timetable_scope WITH =,
    effective_range WITH &&
  ) WHERE (publication_status IN ('ACTIVE', 'SCHEDULED'));

-- Non-overlapping bell periods on same working day (half-open [start, end))
ALTER TABLE time_slots
  ADD CONSTRAINT ex_time_slots_no_overlap
  EXCLUDE USING gist (
    school_id WITH =,
    academic_year_id WITH =,
    working_day_layout_id WITH =,
    int4range(
      (EXTRACT(HOUR FROM start_time)::int * 60 + EXTRACT(MINUTE FROM start_time)::int),
      (EXTRACT(HOUR FROM end_time)::int * 60 + EXTRACT(MINUTE FROM end_time)::int),
      '[)'
    ) WITH &&
  );
```

---

## 6. Snapshot Immutability Defense (`generation_snapshots`)

Absence of `updated_at` and a stored SHA-256 hash do **not** prevent writes on their own. Enforce immutability via **three layers**:
1. **Least-privilege DB role:** Runtime `app_role` receives `SELECT, INSERT` **only** (no `UPDATE`, no `DELETE`) on `generation_snapshots`. Retention cleanup runs strictly via a separate maintenance role checking zero references from published/archived versions.
2. **PostgreSQL trigger (`BEFORE UPDATE OR DELETE`):** Rejects every `UPDATE` unconditionally (snapshots never mutate!), and rejects `DELETE` unless executed by the dedicated **`maintenance_role`** (distinct from `app_role`) setting `SET LOCAL app.retention_purge_approved = 'true'` **AND** verifying zero references from retained/published `timetable_versions` or active `generation_jobs` (no routine `DISABLE TRIGGER`!). See [Audit & Snapshot Retention LLD](../lld/audit-module.md#2-snapshot-immutability-vs-controlled-retention-cleanup-design-resolution).
3. **Application immutability & integrity verification:** Immutable Java record DTO + verify `sha256(input_payload_jsonb) == payload_sha256` before starting CP-SAT.

---

## 7. Additional Key Partial Unique Indexes

- `generation_jobs`: `uq_gen_jobs_one_active_per_school` on `(school_id) WHERE status IN ('QUEUED','RUNNING','CANCEL_REQUESTED')` (cancel-requested jobs **remain active** until resolved!).
- `subject_requirements`: `uq_sr_standard`, `uq_sr_override`.
- `academic_years`: `uq_academic_years_one_active` on `(school_id) WHERE is_active = true`.
- `scheduling_rule_profiles`: `uq_rule_profile_default` on `(school_id, academic_year_id) WHERE is_default = true`.
- `teachers`: `uq_teachers_user_per_school` (`WHERE user_id IS NOT NULL`), `uq_teachers_code_per_school` (`WHERE teacher_code IS NOT NULL`), `uq_teachers_principal_per_school` (`WHERE is_principal_profile = true`).

---

## Related Documentation
- [Data Dictionary](data-dictionary.md) | [Transactions & Concurrency](transactions-and-concurrency.md) | [Relationships](relationships.md) | [Integrity Test Plan](integrity-test-plan.md)
