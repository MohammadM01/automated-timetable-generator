# ADR-0002: PostgreSQL as Primary Database (Instead of MongoDB)

- **Status:** `APPROVED` (Technology Direction)
- **Date:** 2026-12-27

## Context
School timetabling data is deeply relational: Schools → Academic Years → Standards → Divisions → Class Sections → Subjects → Teachers → Teaching Assignments → Timetable Versions → Entries, all constrained by tenant ownership and strict uniqueness rules.

## Problem
Which primary database best guarantees data integrity, multi-tenant relational safety, atomic publication, and durable background job coordination?

## Decision
Use **PostgreSQL** with **Flyway** schema migrations as the single primary relational database.

## Alternatives Considered
1. **MongoDB (Document Store):** Flexible schema for JSON documents. *Rejected* — poor fit for highly normalized cross-entity invariants (composite tenant foreign keys, assignment reconciliation, atomic multi-document publication, `FOR UPDATE SKIP LOCKED` job claiming).
2. **MySQL / MariaDB:** Capable relational option. *Rejected* — weaker native JSONB indexing, no built-in Row-Level Security (RLS) policy option for multi-tenant defense-in-depth (`OQ-016`), and slightly less expressive constraint/locking ecosystem compared to PostgreSQL.
3. **H2 / SQLite:** Lightweight embedded DBs. *Rejected* for production/integration tests — behavioral mismatch with PostgreSQL locking, constraints, and concurrency.

## Benefits
- Strong ACID transactions, composite foreign keys (`(school_id, id)`), `CHECK` constraints, and partial unique indexes.
- Native `JSONB` support for storing immutable generation input snapshots alongside normalized relational tables.
- Mature `FOR UPDATE SKIP LOCKED` primitive enabling a durable job queue without adding Redis/Kafka.
- Optional Row-Level Security (RLS) available for future tenant isolation hardening.
- Broad free-tier demo availability (Neon, Supabase) and industry-standard Testcontainers support.

## Disadvantages
- Requires disciplined versioned Flyway migrations for schema evolution.
- Connection pool sizing must be managed carefully on small cloud tiers.

## Security Implications
- Database-level constraints enforce tenant consistency even if an application bug slips through.
- Supports TLS connections, least-privilege DB roles, and optional RLS policies.

## Performance Implications
- Indexed relational reads handle school timetable grids (`~1,100` rows per medium school) efficiently; exact query latency remains **unbenchmarked** pending implementation.
- Snapshot storage fits comfortably in PostgreSQL `JSONB` (estimated `~175 KB` uncompressed per job; compression/retention policy tracked in `OQ-009`).

## Operational Consequences
- Single database technology to back up, monitor, migrate, and test via Testcontainers.

## Conditions for Revisiting
- Extreme unstructured telemetry/log volume warranting separate analytical/time-series storage.
- Large binary exports/assets warranting external object storage (e.g., S3-compatible).
