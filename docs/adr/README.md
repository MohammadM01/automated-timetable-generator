# Architecture Decision Records (ADRs) — iSM Timetables

This directory records significant architectural decisions, their context, trade-offs, and conditions for revisiting them.

## Status Definitions

- **`APPROVED`** — Approved direction / architectural commitment (implementation not yet started unless noted).
- **`PROPOSED`** — Recommended design awaiting implementation validation or owner sign-off.
- **`SUPERSEDED`** — Replaced by a newer ADR.

## Index

| ADR | Title | Status |
| --- | --- | --- |
| [0001](0001-modular-monolith.md) | Modular Monolith Architecture | `APPROVED` (Direction) / `PROPOSED` (Module Grouping) |
| [0002](0002-postgresql.md) | PostgreSQL as Primary Database (Instead of MongoDB) | `APPROVED` (Direction) |
| [0003](0003-cp-sat-scheduling.md) | Google OR-Tools CP-SAT for Timetable Generation | `APPROVED` (Direction; PoC Pending) |
| [0004](0004-asynchronous-generation.md) | Asynchronous PostgreSQL-Backed Generation Jobs | `PROPOSED` |
| [0005](0005-multi-tenancy.md) | Shared-Schema School-Level Multi-Tenancy Initially | `PROPOSED` (RLS Pending `OQ-016`) |
| [0006](0006-immutable-generation-snapshots.md) | Immutable Generation Input Snapshots | `PROPOSED` |
| [0007](0007-database-identifier-strategy.md) | Database Identifier Strategy (UUIDv7) | `PROPOSED` |
| [0008](0008-relational-integrity-and-tenant-isolation.md) | Composite Tenant Keys & Relational Integrity | `PROPOSED` |
| [0009](0009-timetable-versioning.md) | Timetable Versioning, Occupancy & Publication Exclusivity | `PROPOSED` |
| [0010](0010-job-concurrency-and-persistence.md) | Job Concurrency, Leasing, Fencing & Attempt History | `PROPOSED` |
| [0011](0011-same-origin-container-deployment.md) | Same-Origin Multi-Stage Container Deployment Topology | `PROPOSED` |
