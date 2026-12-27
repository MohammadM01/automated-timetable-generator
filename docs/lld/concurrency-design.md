# Concurrency & Thread-Safety Design — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design)

---

## 1. Core Thread-Safety Rules
- **Spring singletons must be stateless:** Zero mutable instance fields on controllers/services/validators (`@Service`, `@Component`).
- **Immutable solver inputs:** `SchedulingProblem` & `SolverOptions` perform defensive `List.copyOf` / `Set.copyOf` copies.
- **Never use `synchronized` for cross-request/multi-instance correctness:** Always coordinate via PostgreSQL locks, `@Version`, `UNIQUE`, GiST `EXCLUDE`, or fencing tokens!
- **Never inherit request `ThreadLocal` `TenantContext` into background workers:** Worker constructs an explicit `WorkerTenantContext(schoolId, jobId)` strictly from the claimed job row.
- **Executor sizing & bounds (`OQ-010`):**
  - Bounded `ThreadPoolExecutor` (`core = max = maxGlobalConcurrentJobs`, dev baseline **`1`**, tiny bounded queue — excess stays safely in PostgreSQL `QUEUED`!).
  - Separate `num_search_workers` cap inside CP-SAT (dev baseline `1–2` on low-RAM containers).
  - Separate HikariCP pool sizing: short TXs mean small pool (`e.g., 10–15` connections) serves high read/write concurrency effortlessly since **zero connections are held during solving**.
- **Native memory & graceful shutdown:** Cap concurrent native solves to protect off-heap C++ RAM; `SmartLifecycle` calls `cancellationSource.requestCancel()` on active runs during shutdown, awaits bounded drain, and leaves uncompleted leases to recover cleanly.

---

## 2. Twelve Concurrency Scenarios Matrix

| # | Scenario | Initial State | Concurrent Ops | Possible Failure | Shared Mutable State | Sync / DB Mechanism | Retry Behavior | Expected Final State | Test Strategy |
| ---: | --- | --- | --- | --- | --- | --- | --- | --- | --- |
| 1 | **Teacher assignment edits** | Req `6`, assigned `4` | A adds `+2`, B adds `+2` | Write skew → `8 > 6` | `teaching_assignments` sum | `class_sections FOR UPDATE` + sorted `teachers FOR UPDATE` | Re-read / `422` | Total `== 6` (1 wins, 1 rejected) | `DB-IT-018` |
| 2 | **Config revision updates** | `rev = 4` | Teacher edit & subject edit | Lost revision bump | `schools.scheduling_config_revision` | Atomic `UPDATE ... + 1` in global lock order | Auto / `409` on `@Version` | `rev = 6` (strictly monotonic) | Concurrent integration test |
| 3 | **Duplicate generation requests** | `0` active jobs | Double-click / 2 tabs | Double CPU solve | `generation_jobs` | `UNIQUE (school_id, idempotency_key)` + partial `UNIQUE` 1 active/school | Return existing on same key; `409` otherwise | Exactly `1` active job | `DB-IT-019`, `DB-IT-020` |
| 4 | **Worker claim races** | `1` `QUEUED` job | Worker 1 & Worker 2 poll | Double solving | `generation_jobs` row | `TX2` `FOR UPDATE SKIP LOCKED` | Loser polls next | Exactly `1` worker claims | Two-worker integration test |
| 5 | **Worker heartbeat** | `RUNNING` (`token=1`) | Sweeper expires lease during slow heartbeat | Split-brain renewal | `lease_expires_at` | Conditional `UPDATE ... WHERE fencing_token=1 AND lease_owner=?` | Abort solve if `0` rows | Single live lease | Heartbeat unit/int test |
| 6 | **Lease expiry** | Crashed worker (`NOW() > expiry`) | Sweeper sweeps | Stuck job forever | `status`, `attempt_no` | Sweeper closes Attempt 1 + re-queues or fails | Max 2 infra attempts | Recovered or `EXECUTION_FAILURE` | `DB-IT-021` |
| 7 | **Stale worker completion** | Attempt 2 active (`token=2`) | Dead Worker 1 wakes & runs `TX3` | Overwrites newer result | `timetable_versions` / job | Conditional `UPDATE` checking `fencing_token` & `lease_owner` | Discard (`0` rows) | Worker 2 result preserved | `DB-IT-022` |
| 8 | **Generation cancellation** | `RUNNING` | Cancel click + solve finish | `CANCELLED` w/ live candidate | `status`, `outcome` | Conditional `UPDATE` + `BR-022` `CHECK` | Non-winner reads terminal state | Exactly 1 legal terminal state | `DB-IT-023` |
| 9 | **Manual timetable edits** | Draft `v2` (`content_rev=1`) | 2 tabs swap different lessons | Lost update / clash | `scheduled_lesson_slots` | `@Version` on `timetable_versions` + occupancy `UNIQUE` | `409` reload | Consistent version, zero clashes | Draft swap concurrency test |
| 10 | **Concurrent validation** | Draft `v2` edited during revalidation | Revalidate vs draft edit | Stale pass stamped onto new content | `validated_content_revision` | Conditional check `content_rev == expected` & `config_rev == expected` inside TX | Re-run revalidation | Validation bound strictly to checked rev | `DB-IT-027` |
| 11 | **Concurrent publication** | Candidates `C1`, `C2` ready | Principal A publishes `C1`, B publishes `C2` | Overlapping published ranges | `timetable_publications` | `schools FOR SHARE` → `academic_years FOR UPDATE` → GiST `ex_pub_no_overlap` | `409` reload | Single `ACTIVE` / non-overlapping range | `DB-IT-028` |
| 12 | **Export during publication** | `V1` live, `V2` publishing | Download Excel during cutover | Torn mix of `V1` & `V2` lessons | Published version | Single read-only MVCC query pinning resolved `versionId` + frozen labels | Retry harmlessly | Complete `V1` **or** complete `V2` (never mixed!) | Read-consistency int test |

---

## Related Documentation
- [Generation Module LLD](generation-module.md)
- [Transactions & Concurrency](../database/transactions-and-concurrency.md)
- [Cancellation Sequence Diagram](../diagrams/lld-cancellation-sequence.md)
