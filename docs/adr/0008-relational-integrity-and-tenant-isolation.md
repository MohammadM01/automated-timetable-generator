# ADR-0008: Composite Tenant Keys & Relational Integrity

- **Status:** `PROPOSED`
- **Date:** 2026-12-27

## Context
In a shared-schema multi-tenant PostgreSQL database (`ADR-0005`), a single omitted `WHERE school_id = ?` or mismatched foreign key could accidentally link School A's assignment to School B's teacher or mix 2025–2026 classes with 2026–2027 time slots.

## Problem
How do we enforce tenant and academic-year integrity directly inside PostgreSQL rather than relying exclusively on Java validation?

## Decision
Expose `UNIQUE (school_id, id)` on tenant-owned parent tables (and `UNIQUE (school_id, academic_year_id, id)` on year-scoped parents), and enforce **composite foreign keys** `(school_id, ref_id)` / `(school_id, academic_year_id, ref_id)` across all child relationships. Pair with authoritative server-side `TenantContext`, scoped repositories, and optional PostgreSQL RLS (`OQ-016`).

## Alternatives Considered
1. **Single-column FKs (`REFERENCES teachers(id)`):** Simpler DDL, *rejected* — cannot prevent cross-tenant or cross-year references at the database engine level.
2. **Application-only tenant checks:** *Rejected* — one coding bug or bulk script bypass silently corrupts tenant boundaries.
3. **Separate DB per school:** Stronger physical boundary, *rejected initially* for ₹0/early SaaS cost and pooling overhead (`ADR-0005`).

## Benefits
- Physically blocks cross-tenant and cross-academic-year joins/inserts inside PostgreSQL.
- Zero runtime app latency compared to extra defensive DB round-trips.
- Reinforces RLS (`OQ-016`) as an independent defense layer.

## Disadvantages
- Slightly wider composite FK/unique indexes (`+16 B` `school_id` UUID).
- More verbose DDL and JPA `@JoinColumns` mapping definitions.

## Security Implications
- Strong defense against IDOR-style write bugs and accidental cross-school assignment corruption.

## Performance Implications
- Composite unique indexes double as leading `school_id` query indexes, actually accelerating tenant-scoped lookups!

## Operational Consequences
- Every new tenant-owned migration must include `school_id` in PK/UQ/FK constraints per `AGENTS.md`.

## Conditions for Revisiting
- Enterprise compliance contracts mandating physically separate databases.
