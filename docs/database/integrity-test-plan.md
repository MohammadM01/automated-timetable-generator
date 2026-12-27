# Database Integrity Test Plan — iSM Timetables

**Document Status:** `PROPOSED` (Planned Testcontainers + PostgreSQL Integration Suite — **NOT Executed Yet**)  
**Target Stack:** JUnit 5 + Spring Boot Test + Testcontainers PostgreSQL + Flyway (`ddl-auto=validate`)

---

## Integration Test Matrix (`DB-IT-001`–`DB-IT-030`)

| Test ID | Scenario | Related FR / BR / CON | Setup | Operation | Expected Outcome | Enforcement Layer | Expected Failure Behavior |
| --- | --- | --- | --- | --- | --- | --- | --- |
| `DB-IT-001` | Cross-tenant FK rejection | `FR-005`, `BR-001`, `ADR-0008` | School A class, School B teacher | Insert `teaching_assignments` in School A referencing School B teacher | Rejected | DB composite FK | `SQLState 23503` (FK violation) |
| `DB-IT-002` | Cross-year FK rejection | `FR-006`, `ADR-0008` | Year 2025 class, Year 2026 slot | Insert `class_unavailability` mixing Year 2025 class & Year 2026 slot | Rejected | DB composite FK | `SQLState 23503` |
| `DB-IT-003` | Duplicate teacher membership | `FR-001`, `FR-005` | User `U1` active in School A | Insert second `(School A, U1)` in `school_memberships` | Rejected | DB `UNIQUE` | `SQLState 23505` |
| `DB-IT-004` | Duplicate default requirement | `FR-020`, `BR-023` | Active `STANDARD` req `(Std V, Math)` | Insert second active `STANDARD` `(Std V, Math)` | Rejected | DB partial `UNIQUE uq_sr_standard` | `SQLState 23505` |
| `DB-IT-005` | Duplicate division override | `FR-021`, `BR-023` | Active `CLASS_OVERRIDE` `(V-G2, Math)` | Insert second active override `(V-G2, Math)` | Rejected | DB partial `UNIQUE uq_sr_override` | `SQLState 23505` |
| `DB-IT-006` | Nullable uniqueness edge case (`eligibility`) | `FR-031` | Row `(T1, MATH, NULL, NULL)` | Insert duplicate `(T1, MATH, NULL, NULL)` | Rejected | DB `UNIQUE NULLS NOT DISTINCT` (PG 15+) | `SQLState 23505` |
| `DB-IT-007` | Partial-NULL XOR violation (`eligibility` / `sr`) | `FR-020`, `FR-031` | Valid school & teacher | Insert `year=2026, standard_id=NULL` OR `STANDARD` w/ non-null `class_section_id` | Rejected | DB XOR `CHECK` | `SQLState 23514` |
| `DB-IT-008` | Invalid workload limits | `FR-032`, `CON-H05`, `CON-H06` | Teacher `T1` | Insert `max_daily_periods = -1` or `exact_weekly_target > max_weekly_periods` | Rejected | DB `CHECK` | `SQLState 23514` |
| `DB-IT-009` | Invalid lesson block decomposition | `FR-026`, `BR-005` | Math req `weekly_periods = 7` | Save `2 double + 2 single` (`6 != 7`) via service TX | Rejected; nothing saved | Transactional app logic | `422` validation error |
| `DB-IT-010` | Teacher collision in same version | `CON-H01`, `BR-010` | Candidate `V1`, `T1` at `Mon P2` (`C1`) | Insert second occupancy row `T1` at `Mon P2` (`C2`) in `V1` | Rejected | DB `UNIQUE uq_sls_teacher_slot` | `SQLState 23505` |
| `DB-IT-011` | Class collision in same version | `CON-H02`, `BR-010` | Candidate `V1`, `C1` at `Mon P1` (`Math`) | Insert second occupancy row `C1` at `Mon P1` (`Sci`) in `V1` | Rejected | DB `UNIQUE uq_sls_class_slot` | `SQLState 23505` |
| `DB-IT-012` | Double-period overlap (2nd slot clash) | `CON-H01`, `ADR-0009` | `L1` double occupies `(P1, P2)` for `T1` | Insert single `L2` for `T1` at `P2` | Rejected (even though start slots differ!) | DB `uq_sls_teacher_slot` | `SQLState 23505` |
| `DB-IT-013` | Cross-candidate coexistence | `FR-046`, `ADR-0009` | Candidate `V1` uses `T1` at `Mon P1` | Insert Candidate `V2` using `T1` at `Mon P1` | **Accepted** | Scoped `UNIQUE` w/ `timetable_version_id` | Succeeds |
| `DB-IT-014` | Missing occupancy (`dur=2`, 1 row) | `CON-H14`, `BR-010` | Draft `L1` (`duration=2`) w/ only offset `0` | Run Independent Validator / Publish | Validation fails; publish blocked | App TX + Independent Validator | `422` / `hard_violation_count > 0` |
| `DB-IT-015` | Occupancy parent mismatch | `ADR-0009` (Review A) | `L1` in `(V1, V-G1, T1, dur=2)` | Insert occupancy row referencing `L1` w/ `T2` or `V2` or `IX-G2` | Rejected | DB 7-col composite FK `fk_sls_parent_lesson` | `SQLState 23503` |
| `DB-IT-016` | Invalid occupancy offsets (`0,2` or `0,0` or 3 rows) | Review B | `L1` (`duration=2`) | Insert `offset=2` OR duplicate `offset=0` | Rejected | DB `ck_sls_offset_bounds` + `uq_sls_lesson_offset` | `SQLState 23514` / `23505` |
| `DB-IT-017` | Break-crossing or cross-day block | `CON-H15`, `CON-H16` | Break between `P2` & `P3` | Place double at `(P2, P3)` or `(Mon P8, Tue P1)` | Rejected by validator; publish blocked | App TX + Independent Validator | `422` violation |
| `DB-IT-018` | Concurrent assignment write skew | `FR-038`, `BR-006` (Review D) | `V-G1` English req `6`, assigned `4` | 2 threads concurrently add `+2` each | Exactly **1** succeeds, **1** fails (`sum == 6`, never `8`) | `FOR UPDATE` on `class_sections` | Second gets `422` deficit/over-alloc |
| `DB-IT-019` | Concurrent generation requests | `FR-043`, `FR-044` | School A has 0 active jobs | 2 threads POST different `Idempotency-Key`s simultaneously | **1** `QUEUED` created, **1** rejected | DB partial `UNIQUE uq_gen_jobs_one_active_per_school` | `409 Conflict` |
| `DB-IT-020` | Idempotency key conflict | `FR-043` | School A job `J1` w/ key `K1` & fingerprint `F1` | POST same key `K1` w/ different payload (`F2`) | Rejected | App check + `UNIQUE (school_id, idempotency_key)` | `409 Idempotency mismatch` |
| `DB-IT-021` | Worker lease expiry & recovery | `NFR-006`, `ADR-0010` | `RUNNING` job w/ `lease_expires_at < NOW()` | Run lease sweeper | Attempt 1 closed (`LEASE_EXPIRED`), job re-queued (or `FAILED` if max) | DB `NOW()` + transactional sweeper | Attempt 1 preserved in `generation_job_attempts` |
| `DB-IT-022` | Stale worker completion rejected | `NFR-006`, `ADR-0010` | Attempt 1 expired; Attempt 2 running (`token=2`) | Worker 1 commits `TX3` w/ `fencing_token=1` | `0 rows affected`; discarded safely | Conditional `UPDATE` w/ `fencing_token` | Worker 1 logs & discards |
| `DB-IT-023` | Cancellation race vs completion | `FR-044`, `BR-022`, `EC-014` | `RUNNING` job | Simultaneous Cancel + Worker Finish threads | Exactly 1 legal winner (`SUCCEEDED` or `CANCELLED`), never mixed | Conditional `UPDATE` + DB `CHECK` | Non-winning call reports terminal state |
| `DB-IT-024` | Invalid job state combinations | `BR-022` (Review C) | Valid snapshot | Direct SQL insert: `CANCELLED` + `INFEASIBLE`, or `QUEUED` + non-null `lease_owner`, or `SUCCEEDED` + null `completed_at` | Rejected | DB tightened `CHECK` constraint | `SQLState 23514` |
| `DB-IT-025` | Snapshot modification attempt | `BR-012` (Review E) | Existing snapshot `S1` | `UPDATE generation_snapshots` / `DELETE` as `app_role` | Rejected | DB role privileges + `BEFORE UPDATE OR DELETE` trigger | Permission denied / trigger exception |
| `DB-IT-026` | Stale candidate publication blocked | `FR-048`, `BR-019` | Candidate `C1` validated at `rev=4`; live `rev=5` | POST publish on `C1` | Blocked | Publish TX `schools.scheduling_config_revision` check | `409 STALE_CANDIDATE` |
| `DB-IT-027` | Modified candidate publication blocked | `FR-047`, `BR-010` | Candidate edited (`content_revision=2`), validation is `rev=1` | POST publish | Blocked | Publish TX `content_revision` match check | `409 VALIDATION_STALE` |
| `DB-IT-028` | Concurrent publication & overlapping dates | `BR-013`, `ADR-0009` | 2 valid candidates `C1`, `C2` | Concurrent publish w/ overlapping `daterange` | **1** commits, **1** rejected | `academic_years FOR UPDATE` + GiST `ex_pub_no_overlap` | `409 EFFECTIVE_SCOPE_CONFLICT` |
| `DB-IT-029` | Historical version preservation & revocation | `BR-014`, `BR-021`, `AC-019` | Published `V1` w/ teacher `T7`; user membership active | Delete `V1`, delete `T7`, revoke membership | Deletes rejected (`RESTRICT`); revoked member gets `403` next call | DB `RESTRICT` FKs + AuthZ middleware | `SQLState 23503` / `403` |
| `DB-IT-030` | PostgreSQL RLS negative tests *(when enabled, `OQ-016`)* | `NFR-003`, `OQ-016` | Non-superuser `NOBYPASSRLS` app role; School A & B rows | Raw `SELECT` without `WHERE school_id` under `SET LOCAL app.current_school_id = A`; then with missing setting | Sees **only** School A rows; missing context returns **0** rows | PostgreSQL RLS (`FORCE ROW LEVEL SECURITY`) | Zero cross-tenant rows leaked |

---

## Related Documentation
- [Constraints & Integrity](constraints-and-integrity.md)
- [Transactions & Concurrency](transactions-and-concurrency.md)
- [Tenant Isolation & RLS](tenant-isolation.md)
