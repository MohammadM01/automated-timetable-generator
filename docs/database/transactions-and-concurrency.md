# Transactions, Locking & Concurrency Control — iSM Timetables

**Document Status:** `PROPOSED` (Refined Phase 3.1)

---

## 1. PostgreSQL Isolation Levels Selected

- **`READ COMMITTED` (Default):** CRUD, queries, worker job claiming (`SKIP LOCKED`), and publication (paired with explicit `SELECT ... FOR UPDATE`, `@Version`, composite `UNIQUE`, or GiST `EXCLUDE`).
- **`REPEATABLE READ` (`TX1` snapshot capture):** Guarantees all reads assembling `generation_snapshots` see **one consistent point-in-time snapshot** — preventing mixed-revision reads between `schools.scheduling_config_revision` and child config rows without blocking writers! Retry bounded on `SQLState 40001`.
- **`SERIALIZABLE` (Not used globally):** Avoids unnecessary abort/retry overhead when targeted `FOR UPDATE` row locks + constraints prevent write skew deterministically.

---

## 2. Review D — Assignment Reconciliation & Write-Skew Prevention

**Problem:** Class `V-G1` requires `6` English periods (currently `4` assigned). Request A adds `2` and Request B adds `2`. Under ordinary `READ COMMITTED`, both read `SUM = 4`, both pass `4 + 2 <= 6`, and commit **`8 > 6` (classic write skew!)**.

**Selected Narrow Locking Mechanism (No Whole-School Lock!):**
1. Lock the affected **`class_sections`** row(s) **`FOR UPDATE`** (in ascending UUID order if multiple).
   - **Why `class_sections` instead of `subject_requirements`?** Because when a class *inherits* from a Standard default with **no division override row**, locking the Standard row would unnecessarily block sibling divisions (`V-G2`, `V-G3`). Locking the concrete **`class_sections`** row serializes **only that class** whether it inherits or overrides!
2. If enforcing hard teacher capacity caps on save, also lock the affected **`teachers`** row(s) **`FOR UPDATE`** (sorted by ascending UUID).
3. **Only after acquiring locks**, recompute `SUM(allocated_weekly_periods)` and validate against the effective requirement + teacher bounds.
4. Commit mutation + bump `schools.scheduling_config_revision` (last, or consistently per lock order below!).

### Analysis of All 8 Related Concurrency Cases

| Case | Race Risk | Prevention Mechanism |
| --- | --- | --- |
| Concurrent teacher workload cap edits | Lowering cap below newly added assignments | Lock **`teachers`** row `FOR UPDATE` + `@Version` on `teacher_workload_policies` |
| Concurrent division override create/delete | Two overrides created or override races assignment | Lock **`class_sections`** row `FOR UPDATE` + `uq_sr_override` partial unique index |
| Standard-level demand change | Updating `V` Math `7→6` while `V-G1` adds assignment | Lock `standards` row (or `schools` revision counter) briefly + pre-gen validator re-checks all divisions |
| Teaching assignment removal | Deleting assignment while lock/lesson added | `ON DELETE RESTRICT` from `scheduled_lessons`, `CASCADE` from `locked_lessons`, lock `class_sections` `FOR UPDATE` |
| Assignment change during snapshot creation | Snapshot mixes old rev `4` with new rev `5` rows | **`REPEATABLE READ`** in `TX1` captures one atomic MVCC snapshot |
| Concurrent teacher deactivation | Assigning teacher while another tab deactivates | Lock **`teachers`** row `FOR UPDATE`; verify `is_active = true` |
| Simultaneous Excel imports *(V1.3)* | Two batch imports race on same classes/teachers | Lock all affected `class_sections` & `teachers` sorted by UUID; atomic all-or-nothing TX (`BR-016`) |
| Multiple teachers/classes affected | AB/BA deadlock | **Deterministic Global Lock Order** below + bounded retry on `40P01`/`40001` |

**Deterministic Global Lock Order:**  
`schools` → `academic_years` → `standards` → `class_sections` *(UUID asc)* → `teachers` *(UUID asc)* → `timetable_versions` → `timetable_publications` → `generation_jobs`

---

## 3. Review E — Snapshot Capture Race Prevention

Scenario: Generation starts → reads `scheduling_config_revision = 4` → Request B commits teacher availability edit (`rev = 5`) → Generation reads remaining config rows → saves snapshot.
- Under `READ COMMITTED`, the snapshot would **mix `rev=4` and `rev=5`**!
- Under **`REPEATABLE READ` (`TX1`)**, PostgreSQL pins a single MVCC snapshot at the first statement of `TX1`. Every subsequent read (`schools`, `time_slots`, `teachers`, `subject_requirements`, `teaching_assignments`, `locked_lessons`) sees **exactly `rev = 4`** consistently!
- If `TX1` hits `SQLState 40001` (serialization conflict), retry cleanly (max 2 retries with jitter).
- *Note:* Reproducibility preserves exact inputs and metadata, **not** bit-identical multi-threaded CP-SAT output across different runtime versions/CPU counts.

---

## 4. Review F — Publication Effective-Date & Authoritative Lock Target

**Clarification (removing vague "pointer" wording):** There is **NO separate `publication_pointers` table** in the 33-table schema. The **authoritative publication lookup** is `timetable_publications` filtered by `(school_id, academic_year_id, timetable_scope = 'WHOLE_SCHOOL', publication_status IN ('ACTIVE','SCHEDULED'))`, and the **authoritative serialization lock target** during publish is **`academic_years` (`FOR UPDATE`)** (which ALWAYS exists even when zero publications exist yet!).

### Handling All 8 Publication Scenarios

| # | Scenario | Atomic Behavior |
| ---: | --- | --- |
| 1 | Two principals publish simultaneously | Both lock `academic_years` `FOR UPDATE` → serialized cleanly; second sees updated state/version (`409`). |
| 2 | Same candidate published twice | `Idempotency-Key` / state check prevents duplicate `ACTIVE` rows. |
| 3 | Two candidates published for overlapping dates | GiST `ex_pub_no_overlap` rejects the second overlapping `daterange` (`409 EFFECTIVE_SCOPE_CONFLICT`). |
| 4 | Config change during publication | Publish TX re-reads `schools.scheduling_config_revision` (holding lock order `schools` `FOR SHARE` → `academic_years` `FOR UPDATE`); mismatch aborts with `409 STALE_CANDIDATE`. |
| 5 | Candidate edited during publication | Publish TX locks `timetable_versions` row (`FOR UPDATE`), verifies `content_revision == latestValidation.validated_content_revision` (`409` on drift). |
| 6 | DB failure mid-publish | Full transaction rollback — prior `ACTIVE` publication remains completely untouched! |
| 7 | Cancel future `SCHEDULED` publication | Sets `publication_status = 'CANCELLED'` (excluded from GiST index). If `leaveGap = false` and predecessor `A` exists, extends `A` **only** to `min(nextSuccessor.lower(), ∞)` — e.g., with `A [Jan 1, Apr 1)`, `B [Apr 1, Jul 1)`, `C [Jul 1, )`, cancelling `B` extends `A` to **`[Jan 1, Jul 1)`** leaving `C` intact! If `C` (final) is cancelled, `A` extends to `[start, )`. If no predecessor or `leaveGap = true`, gap stays explicit and reported. |
| 8 | Attempt to edit a `PUBLISHED`/`SUPERSEDED` version | Service rejects edits unconditionally (`version_kind NOT IN ('CANDIDATE','DRAFT')` → `409 IMMUTABLE_VERSION`); edit only by cloning a new `DRAFT`! |

**Replacing an Open-Ended Range `[2026-06-15, )` with New Effective Date `2026-10-01`:**
- Inside one atomic publish TX (holding `academic_years` `FOR UPDATE`):
  - If `newStart <= oldStart` (immediate full replacement): mark old row `SUPERSEDED` (excluded from GiST).
  - If `newStart > oldStart` (future cutover preserving past effective history): update old row's `effective_range` to `[oldStart, newStart)` (and `ACTIVE` if still covering today, or `SUPERSEDED` once cutover occurs), insert new `SCHEDULED` (or `ACTIVE`) row with `[newStart, )`, link `replaced_by_publication_id`, write `audit_events`. Zero overlap at any date!

---

## 5. Review G — `generation_job_attempts` Design Choice

**Explicit Decision: Design A — One Mutable Lifecycle Row per Attempt** (correcting prior "append-only" phrasing!):
- Inserted inside `TX2` when claimed (`ended_at = NULL`, `stop_reason = NULL`, `failure_reason = NULL`).
- Updated **once** when that attempt reaches its terminal result (`ended_at`, `stop_reason`, `failure_reason`, `error_summary`) — **never** deleted or overwritten by subsequent retries.
- **Retry history preserved:** If Attempt 1 suffers `LEASE_EXPIRED` and Attempt 2 succeeds (`NATURAL_COMPLETION`), Attempt 1 stays intact forever as diagnostic evidence!

---

## 6. Transaction Matrix (Core `16` Operations)

| # | Operation | Isolation | Lock Target | Retry / Idempotency |
| ---: | --- | --- | --- | --- |
| 1 | School registration | `READ COMMITTED` | `UNIQUE lower(email)` | `409` on duplicate email |
| 2 | Teacher config / cap change | `READ COMMITTED` | `schools` (`FOR UPDATE` rev) + `teachers` (`FOR UPDATE`) + `@Version` | `409` reload |
| 3 | Standard subject update | `READ COMMITTED` | `schools` + `standards` + `@Version` | `409` reload |
| 4 | Division override create/delete | `READ COMMITTED` | `schools` + `class_sections` + `uq_sr_override` | `409` duplicate |
| 5 | Teaching assignment change | `READ COMMITTED` | `schools` + sorted `class_sections` + sorted `teachers` (`FOR UPDATE`) | `409` reload |
| 6 | Excel bulk import *(V1.3)* | `READ COMMITTED` | Sorted `class_sections` + `teachers` (`FOR UPDATE`), all-or-nothing | Upload hash optional |
| 7–8 | Snapshot + generation job (`TX1`) | **`REPEATABLE READ`** | `UNIQUE (school_id, idempotency_key)` + `uq_gen_jobs_one_active_per_school` | Max 2 retries on `40001` |
| 9 | Worker job claim (`TX2`) | `READ COMMITTED` | `FOR UPDATE SKIP LOCKED` on `generation_jobs` (conn released before solve!) | Safe multi-worker |
| 10 | Lease renewal / heartbeat | `READ COMMITTED` | Conditional `WHERE id=? AND fencing_token=? AND lease_owner=?` | Abort if `0` rows |
| 11 | Job completion (`TX3`) | `READ COMMITTED` | Conditional `(status, fencing_token, lease_owner)` + attempt final update | Transient retry inside lease |
| 12 | Cancellation request | `READ COMMITTED` | Conditional `status` transition (`QUEUED`→`CANCELLED` or `RUNNING`→`CANCEL_REQUESTED`) | Idempotent |
| 13 | Manual draft edit | `READ COMMITTED` | Reject non-draft; `@Version` on `timetable_versions` + occupancy `UNIQUE` | `409` reload |
| 14 | Candidate revalidation | `READ COMMITTED` | Validate in memory; short TX writes `timetable_validations` if rev unchanged | Re-run safely |
| 15–16 | Publish / replace / rollback | `READ COMMITTED` | `schools` (`FOR SHARE`) → `academic_years` (`FOR UPDATE`) → `timetable_versions` (`FOR UPDATE`) + GiST | `Idempotency-Key` |

> **Hard Rule:** **Zero database transactions held open during CP-SAT solves or Excel streaming exports.**

---

## Related Documentation
- [Constraints & Integrity](constraints-and-integrity.md)
- [Integrity Test Plan](integrity-test-plan.md)
- [ADR-0009](../adr/0009-timetable-versioning.md) | [ADR-0010](../adr/0010-job-concurrency-and-persistence.md)
