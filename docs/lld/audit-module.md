# Audit Module & Controlled Snapshot Retention LLD — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design — Resolves Snapshot Trigger vs. Retention Cleanup!)  
**Module:** `audit` | **Owned Tables:** `audit_events` *(plus retention coordination port for `generation_snapshots`)*

---

## 1. Audit Module Design

```java
public interface AuditEventPort {
    void record(AuditEntry entry); // joins caller TX (atomic with business change!)
    void recordSecurityDenial(AuditEntry entry); // REQUIRES_NEW so denial persists even after rollback/403!
}

public record AuditEntry(
    SchoolId schoolId,        // nullable ONLY for pre-tenant AUTH_* events (DB CHECK!)
    UUID actorUserId,         // nullable for anonymous login attempts
    String action,            // e.g., TIMETABLE_PUBLISHED, CANDIDATE_REVALIDATED
    String entityType,
    UUID entityId,
    String correlationId,
    AuditOutcome outcome,     // SUCCESS, DENIED, FAILED
    Map<String, Object> safeMetadata // strictly non-PII, non-secret!
) {}
```

- **Events Requiring Audit Records:** Registration, login success/failure, password reset request/confirm, membership revocation, cross-tenant denials (`REQUIRES_NEW`), scheduling-relevant config updates, generation requests/cancels/outcomes, revalidations, manual edits, publications, cutovers, rollbacks, and maintenance snapshot purges.
- **No Sensitive Data:** Never log passwords, reset tokens, session cookies, API keys, or teacher contact info inside `safe_metadata_jsonb`.
- **Failure Behavior:** Business-action audit writes join the caller's TX (ensuring atomic audit fidelity). Security denial writes use `REQUIRES_NEW` wrapped defensively so a transient audit fault never masks a `403` response.

---

## 2. Snapshot Immutability vs. Controlled Retention Cleanup *(Design Resolution!)*

**Problem Identified:** Phase 3.1 proposed `INSERT`/`SELECT`-only runtime DB privileges **plus** a `BEFORE UPDATE OR DELETE` immutability trigger on `generation_snapshots`. Without a narrow controlled cleanup path, future owner-approved retention purging (`OQ-009`) would conflict with that trigger — while routinely running `ALTER TABLE ... DISABLE TRIGGER` is dangerous!

**Proposed Controlled Mechanism (No Routine Trigger Disabling!):**
1. **Normal runtime role (`app_role`):** Granted `SELECT, INSERT` **only** (zero `UPDATE`, zero `DELETE` privileges on `generation_snapshots`). Background workers and web requests **cannot** modify or delete snapshots.
2. **Database trigger (`BEFORE UPDATE OR DELETE`):**
   - **Always rejects `UPDATE`** unconditionally (even for privileged roles — snapshots never mutate!).
   - Rejects `DELETE` **unless** executed by the dedicated **maintenance role** (`maintenance_role`, distinct from `app_role` and migration owner) setting transaction-local `SET LOCAL app.retention_purge_approved = 'true'`, **AND** verifying inside the same trigger/SQL that `NOT EXISTS` any referencing `timetable_versions` (`PUBLISHED`, `SUPERSEDED`, or `ARCHIVED`) or active `generation_jobs`!
3. **Audited Maintenance Operation (`SnapshotRetentionJob` — Future, Disabled Until `OQ-009` Approved):**
   - Runs as a separate admin/maintenance task (not reachable from public HTTP APIs).
   - Selects **only** unreferenced expired snapshots matching owner-approved retention policy (`OQ-009`).
   - Deletes inside bounded batches, emitting a permanent `SNAPSHOT_RETENTION_PURGED` audit record (count, school scope, policy ID, cutoff date — **never** payload content).
4. **Still Open (`OQ-009`):** Exact retention durations remain **`OPEN (OWNER)`** — no purge executes automatically until formally approved.

*(Synchronized cleanly with [database/constraints-and-integrity.md](../database/constraints-and-integrity.md) and [database/lifecycle-and-retention.md](../database/lifecycle-and-retention.md)!)*

---

## Related Documentation
- [Database Lifecycle & Retention](../database/lifecycle-and-retention.md)
- [Database Constraints & Integrity](../database/constraints-and-integrity.md)
