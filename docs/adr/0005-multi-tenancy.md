# ADR-0005: Shared-Schema School-Level Multi-Tenancy Initially

- **Status:** `PROPOSED` (RLS decision open in `OQ-016`)
- **Date:** 2026-12-27

## Context
**iSM Timetables** is a commercial SaaS where each **School** is an isolated tenant. V1.0 serves one school operationally while preparing cleanly for many independent schools without multiplying database hosting costs.

## Problem
Which multi-tenancy isolation model balances security, operational simplicity, migrations, and ₹0 early-stage economics?

## Decision
Use a **single shared PostgreSQL database and schema** with mandatory `school_id` scoping on tenant-owned tables, **composite foreign keys** (`(school_id, ref_id)`), tenant-aware unique indexes, authoritative server-side `TenantContext` derived from DB memberships (`BR-002`), and automated cross-tenant negative integration tests. Evaluate **PostgreSQL Row-Level Security (RLS)** as defense-in-depth (`OQ-016`).

## Alternatives Considered
1. **Separate Database per School:** Strongest physical isolation. *Rejected initially* — high cost, connection pool proliferation, complex migrations across dozens/hundreds of databases.
2. **Separate Schema per School:** Moderate isolation. *Rejected initially* — Flyway migration fan-out across N schemas adds operational complexity and complicates cross-tenant job claiming (`generation_jobs`).
3. **Single-Tenant Deployment (No `school_id`):** *Rejected* — forces costly retrofits when onboarding a second school.

## Benefits
- Lowest infrastructure cost (compatible with single free-tier Postgres demo DB).
- Single Flyway migration pass and unified HikariCP connection pool.
- Clean unified polling table for background generation workers.

## Disadvantages
- Application-layer bug omitting `school_id` could risk data leakage if defense-in-depth layers aren't strictly maintained.
- Noisy-neighbor CPU/storage sharing requires per-tenant job limits and future quotas.

## Security Implications
- Never trust client-supplied `schoolId`.
- Composite FKs block accidental cross-tenant links at the database engine level.
- Mandatory negative tests (`AC-001`) verify School A cannot access/modify/export School B data.

## Performance Implications
- Leading `school_id` in primary/composite indexes keeps tenant queries selective; pooling stays optimal.

## Operational Consequences
- Every new table, query, job, export, and audit record must adhere to tenant-scoping rules in `docs/architecture/multi-tenancy.md`.

## Conditions for Revisiting
- Enterprise school contracts mandating physically dedicated databases (data residency/compliance).
- Sustained noisy-neighbor I/O or query pressure from a very large tenant cluster.
