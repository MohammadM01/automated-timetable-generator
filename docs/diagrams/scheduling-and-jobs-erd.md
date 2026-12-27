# ER Diagram: Generation Snapshots & Async Jobs

**Document Status:** `PROPOSED` (Phase 3 Design)

## 1. Purpose
Models immutable scheduling input snapshots, persistent PostgreSQL-backed generation jobs (with `BR-022` checks, lease ownership, fencing tokens, and idempotency), and mutable one-row-per-attempt retry history.

## 2. Mermaid Diagram

```mermaid
erDiagram
    schools {
        uuid id PK
        bigint scheduling_config_revision
    }
    academic_years {
        uuid id PK
        uuid school_id FK
    }
    scheduling_rule_profiles {
        uuid id PK
        uuid school_id FK
    }
    generation_snapshots {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        uuid rule_profile_id FK
        bigint source_config_revision
        smallint snapshot_schema_version
        varchar solver_version
        jsonb input_payload_jsonb
        varchar payload_sha256
        timestamptz created_at
    }
    generation_jobs {
        uuid id PK
        uuid school_id FK
        uuid academic_year_id FK
        uuid snapshot_id FK
        varchar status
        varchar outcome
        varchar stop_reason
        varchar failure_reason
        varchar idempotency_key
        smallint attempt_no
        smallint max_attempts
        bigint fencing_token
        varchar lease_owner
        timestamptz lease_expires_at
        timestamptz heartbeat_at
    }
    generation_job_attempts {
        uuid id PK
        uuid school_id FK
        uuid job_id FK
        smallint attempt_no
        bigint fencing_token
        varchar worker_id
        varchar stop_reason
        varchar failure_reason
        timestamptz started_at
        timestamptz ended_at
    }

    schools ||--o{ generation_snapshots : freezes
    academic_years ||--o{ generation_snapshots : scopes
    scheduling_rule_profiles ||--o{ generation_snapshots : supplies_weights
    generation_snapshots ||--|{ generation_jobs : inputs_for
    generation_jobs ||--o{ generation_job_attempts : logs_attempts
```

## 3. Keys, Cardinalities & Integrity
- **Immutable snapshots:** `generation_snapshots` has zero `updated_at` column and `RESTRICT` delete from `generation_jobs`. Excludes unnecessary personal contact PII.
- **One active job per school:** Partial `UNIQUE (school_id) WHERE status IN ('QUEUED','RUNNING','CANCEL_REQUESTED')`.
- **Idempotency:** `UNIQUE (school_id, idempotency_key)` + `request_fingerprint` check.
- **Legal states:** SQL `CHECK` constraint enforces `BR-022` `(status, outcome, failure_reason)`.
- **Retry history preserved:** `generation_job_attempts` keeps attempt 1's crash/timeout reason intact even after attempt 2 succeeds.

## 4. Example Data Flow
`TX1` (`REPEATABLE READ`) writes `generation_snapshots` + `generation_jobs (QUEUED)`. `TX2` claims via `FOR UPDATE SKIP LOCKED`, increments `attempt_no`/`fencing_token`, inserts `generation_job_attempts`, and releases the DB connection. `TX3` checks `(status, fencing_token, lease_owner)` before persisting results.

## 5. Common Interview Questions
- **Why keep `generation_job_attempts` separate from `generation_jobs`?** So a successful retry never erases diagnostic history of why the first attempt crashed or timed out.
- **Why monotonic `fencing_token`?** Even if a crashed worker wakes up after a retry started, its `TX3` conditional `UPDATE` matches `0` rows.
