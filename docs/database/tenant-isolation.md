# Multi-Tenant Database Security & RLS Evaluation — iSM Timetables

**Document Status:** `PROPOSED` (Phase 3 Design — RLS Evaluated, **NOT Implemented or Tested Yet**)

---

## 1. Two Separate Defense Layers

Never conflate application filtering with database-enforced isolation:

> **Important Distinction:** Database composite foreign keys and unique constraints prevent **cross-tenant structural corruption** (not authorization!). Server-derived `TenantContext` + membership checks remain mandatory on every request (`BR-002`).

- **Layer A — Application & Relational Schema Isolation (Mandatory in V1.0):**
  1. Server-derived `TenantContext` strictly from authenticated `school_memberships` (`BR-002` — client-supplied `schoolId` never trusted).
  2. Tenant-scoped repository methods on every query/mutation (zero exposed bare `findById(id)` on tenant records).
  3. **Composite Foreign Keys `(school_id, ref_id)`** across every tenant-owned relationship (e.g., `teaching_assignments` in School A **physically cannot** reference a teacher or class from School B!).
  4. **Cross-academic-year Composite FKs `(school_id, academic_year_id, ref_id)`** blocking mixing 2025–2026 classes with 2026–2027 time slots.
  5. Tenant-aware `UNIQUE` constraints (`UNIQUE (school_id, code)`, `UNIQUE (school_id, idempotency_key)`).
  6. Background worker checks `snapshot.school_id == job.school_id` before solving and saving.
  7. Exports, audit logs, and uploaded logo metadata all carry & check `school_id`.
  8. Automated **two-tenant negative Testcontainers suite** (`School A` attempting CRUD, job poll, publish, export against `School B` IDs).

- **Layer B — PostgreSQL Row-Level Security / RLS (Explicit Hardening Evaluation — `OQ-016`):**
  Database-engine policy restricting visible/writable rows even if a developer writes raw SQL forgetting `WHERE school_id = ?`.

---

## 2. Composite Foreign Key Example (Illustrative SQL)

```sql
-- Parent exposes tenant-scoped unique key alongside UUID PK
ALTER TABLE teachers
  ADD CONSTRAINT uq_teachers_school_id UNIQUE (school_id, id);

ALTER TABLE class_sections
  ADD CONSTRAINT uq_class_sections_school_year_id UNIQUE (school_id, academic_year_id, id);

-- Child CANNOT link School A's assignment to School B's teacher or wrong year's class!
ALTER TABLE teaching_assignments
  ADD CONSTRAINT fk_ta_teacher
    FOREIGN KEY (school_id, teacher_id) REFERENCES teachers (school_id, id) ON DELETE RESTRICT,
  ADD CONSTRAINT fk_ta_class
    FOREIGN KEY (school_id, academic_year_id, class_section_id)
    REFERENCES class_sections (school_id, academic_year_id, id) ON DELETE RESTRICT;
```

---

## 3. PostgreSQL RLS Technical Evaluation (`OQ-016`)

### Proposed Policy Design *(Illustrative Only)*
```sql
ALTER TABLE teachers ENABLE ROW LEVEL SECURITY;
ALTER TABLE teachers FORCE ROW LEVEL SECURITY;

CREATE POLICY p_teachers_tenant_isolation ON teachers
  USING (school_id = NULLIF(current_setting('app.current_school_id', true), '')::uuid)
  WITH CHECK (school_id = NULLIF(current_setting('app.current_school_id', true), '')::uuid);
```

### Critical Operational Requirements & Risks
| Aspect | Requirement / Risk |
| --- | --- |
| **Application DB Role** | Must be a **non-superuser, `NOBYPASSRLS`** role. Superusers and table owners (without `FORCE ROW LEVEL SECURITY`) bypass RLS silently! |
| **Migration Role (Flyway)** | Separate privileged owner role runs migrations & DDL; runtime app role gets DML only. |
| **Transaction-Local Context** | **Always** use `SET LOCAL app.current_school_id = '...'` (never session-level `SET`!) so pooled HikariCP connections reset automatically on commit/rollback and never leak Tenant A into Tenant B's reused connection. |
| **Missing Tenant Context** | `NULLIF(..., '')::uuid` returns `NULL`, matching **zero rows** (fail-closed default!). |
| **Background Worker & Sweeper** | Claiming `QUEUED` jobs (`SKIP LOCKED`) and expiring leases span **all** schools — requires either a dedicated narrowly-scoped worker/claim function (`SECURITY DEFINER`) or separate worker policy before binding `SET LOCAL` to the claimed job's `school_id` for solving/saving! |
| **Membership Revocation** | Checked on every authenticated request via `school_memberships.is_active = true`; revoking membership takes effect immediately on the next request. |
| **Platform Admin Boundary** | Future support/ops role must never share the app tenant bypass casually; read-only diagnostics must be explicitly scoped and audited. |

### Recommendation on RLS Timing
- **V1.0 Baseline:** Make **Layer A** (authoritative `TenantContext` + scoped queries + composite FKs + cross-tenant Testcontainers suite) **mandatory from Day 1**.
- **RLS Rollout:** Introduce **Layer B (PostgreSQL RLS)** either at the end of initial backend schema stabilization or as an explicit **V1.0 Security Hardening milestone before onboarding external pilot schools** — **once** tested thoroughly with HikariCP connection pooling, Spring transactions, and the cross-tenant job sweeper. Never claim RLS is active before automated negative tests prove a non-superuser role is blocked on leaked queries.

---

## Related Documentation
- [Multi-Tenancy Architecture](../architecture/multi-tenancy.md)
- [ADR-0005: Shared Database Multi-Tenancy](../adr/0005-multi-tenancy.md)
- [ADR-0008: Relational Integrity & Tenant Isolation](../adr/0008-relational-integrity-and-tenant-isolation.md)
