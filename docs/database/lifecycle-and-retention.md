# Data Lifecycle & Retention — iSM Timetables

**Document Status:** `PROPOSED` (Retention durations remain **`OPEN (OWNER)`** under `OQ-009` — no unapproved legal obligations invented)

---

## 1. Lifecycle Action Definitions

- **Hard Delete:** Physical `DELETE` — used **only** for temporary/ephemeral artifacts or unreferenced draft rules (`password_reset_tokens`, expired `spring_session`, temporary uploads, owner-approved purge of unselected stale drafts).
- **Soft Delete / Deactivation:** Setting `is_active = false` (or `status = 'ARCHIVED'`) — preserves referential integrity with historical timetables and audit logs.
- **Immutable Record:** Never updated or deleted during normal operations (`generation_snapshots`, `published` / `superseded` `timetable_versions`, `audit_events`).
- **One Mutable Lifecycle Row per Attempt:** `generation_job_attempts` is inserted when claimed and updated **once** to its terminal state on finish/expiry — never deleted or overwritten by later retries.

---

## 2. Entity Lifecycle Matrix

| Entity Family | Creation | Update | Deactivation / Archive | Deletion Eligibility | Historical Impact |
| --- | --- | --- | --- | --- | --- |
| `users` | Register / invite | Profile, password hash | `is_active = false` | Account deletion request (anonymize personal fields, retain audit actor UUID!) | Audit trail remains attributable |
| `schools` & `school_settings` | Atomic onboarding | Profile, settings, revision | `status = 'SUSPENDED'` / `'CLOSED'` | Controlled offboarding export + retention hold (`OQ-009`) | Whole-tenant archive |
| `password_reset_tokens` | Recovery request | Mark `used_at` | Expiry (`expires_at < NOW()`) | **Hard delete** expired/used tokens periodically | Zero |
| `school_assets` (logos) | Upload validated | Replace asset | Mark inactive | Hard delete replaced/orphaned files after grace window | Keep published export copy if embedded |
| `academic_years` / `terms` | Setup / rollover | Edit dates (draft) | `status = 'ARCHIVED'` | Never hard delete once timetables exist (`RESTRICT`) | Preserves history |
| `standards`, `class_sections`, `subjects`, `teachers` | Setup | Edit metadata | `is_active = false` (`BR-014`) | Hard delete **only** if zero historical assignments/timetables (`RESTRICT`) | Deactivated staff/subjects still visible in past timetables! |
| `subject_requirements` / `division_overrides` | Setup | Edit + bump revision | `is_active = false` | Hard delete override row to **restore Standard inheritance** (`BR-023`) | Snapshots already frozen |
| `teaching_assignments` | Setup | Edit load + bump revision | `is_active = false` | Hard delete only if never referenced by `scheduled_lessons` (`RESTRICT`) | Past timetables preserve history |
| `generation_snapshots` | Atomic w/ job (`TX1`) | **Immutable** | — | Eligible for cleanup **only** if zero published/archived versions reference it (`OQ-009`) | Published versions keep repro snapshot |
| `generation_jobs` & `attempts` | Request / worker retry | State transitions per `BR-022` | Terminal state | Failed/temp job metadata retained per `OQ-009` policy | Keep published lineage |
| `timetable_versions` (unselected `CANDIDATE` / `DRAFT`) | Solver / clone | Edit draft only (`content_revision++`) | `ARCHIVED` | Hard delete eligible via configurable retention job (`OQ-009`) — **cascades** lessons & slots | Zero impact on published |
| `timetable_versions` (`PUBLISHED` / `SUPERSEDED`) | Atomic publish | **Immutable** (labels frozen!) | `SUPERSEDED` / `ARCHIVED` | **Preserved** (`RESTRICT` FK from `timetable_publications`) | Official school record |
| `timetable_validations` | Gen / edit / revalidate | **Immutable** | — | Follows owning `timetable_versions` | Audit proof of validity |
| `audit_events` | Append-only event | **Immutable** | — | Retention window open (`OQ-009`) | Security/compliance history |

---

## 3. Common Real-World Scenarios

1. **Teacher leaves school mid-year or next year:** Deactivate (`is_active = false`) + end future `teaching_assignments`. Past published timetables still show their frozen historical name (`BR-021`, `AC-019`).
2. **Subject removed from curriculum:** Deactivate `subjects` row; never cascade-delete past versions.
3. **Academic year rollover (V1.1):** Create new `academic_years` row, copy active structure/teachers into the new year; prior year stays intact and read-only.
4. **School account closure:** Mark `status = 'CLOSED'`, revoke memberships/sessions, offer full export, hold/purge according to future commercial/legal policy (`OQ-009`).
5. **Failed generation cleanup:** Delete only orphaned temp artifacts after configurable window while retaining summary metrics/failure outcomes for diagnostics.
6. **Personal data deletion requests:** Anonymize PII fields on `users` (replace email/name with anonymized tombstone) while keeping immutable internal UUID references in `audit_events` and historical timetables intact.

> **Open Policy (`OQ-009`):** Exact retention durations (e.g., how many unselected drafts, failed jobs, snapshots, and audit logs to keep) remain **explicitly unresolved** awaiting owner, storage-cost, and legal review. No arbitrary hard-coded TTL is approved yet.

---

## Related Documentation
- [Relationships & Delete Actions](relationships.md)
- [Open Questions (`OQ-009`)](../01-requirements.md#8-product-decision-register-oq-001oq-020)
