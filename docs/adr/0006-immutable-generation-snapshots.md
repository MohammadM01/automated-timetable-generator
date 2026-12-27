# ADR-0006: Immutable Generation Input Snapshots

- **Status:** `PROPOSED`
- **Date:** 2026-12-27

## Context
A principal may edit teacher availability, subject period counts, or class rules *while* a background generation job is queued or running, or weeks after a timetable was published.

## Problem
How do we prevent torn/inconsistent solver inputs, ensure historical timetables remain explainable/auditable, and clearly detect when a candidate has gone stale?

## Decision
Capture an **immutable serialized snapshot** of all effective scheduling inputs (calendar slots, teachers, principal rules, standards/classes/subjects/blocks, assignments, locks, soft weights, and `config_version`) inside the same transaction that creates a `generation_jobs` row (`TX1`). Generation reads exclusively from that snapshot.

## Alternatives Considered
1. **Worker Reads Live Mutable Tables When Claimed:** *Rejected* — mid-edit races produce inconsistent inputs (e.g., half-updated assignments), non-reproducible bugs, and unexplainable historical candidates.
2. **Database-Level Table Cloning per Job:** *Rejected* — heavyweight schema/storage churn and unnecessary relational bloat.
3. **Full Event Sourcing of All Config Entities:** *Rejected* — high architectural complexity for modest configuration volume.

## Benefits
- **Zero torn reads:** Running jobs remain immune to concurrent principal edits (`BR-012`, `AC-014`).
- **Auditability & debugging:** Exact inputs that produced an `INFEASIBLE` error or a winning timetable are preserved.
- **Simple staleness detection:** Compare `snapshot.config_version` with live `school.config_version` before publication.
- **Worker decoupling:** Standalone future workers need only fetch the snapshot payload — no live config joins required.

## Disadvantages
- Adds modest DB storage per job (estimated `~100–250 KB` uncompressed / `~20–50 KB` compressed JSON; see `docs/02-capacity-estimation.md`).
- Snapshot schema requires versioning (`snapshotSchemaVersion`) so old snapshots remain readable after model upgrades.

## Security Implications
- Snapshots contain school scheduling structure (and teacher internal IDs — avoid embedding unnecessary personal contact details like emails/phone numbers).
- Strictly tenant-scoped (`school_id`) and verified against the owning job before solving.

## Performance Implications
- Snapshot serialization occurs once per generation request (fast in-memory read of a few hundred rows).
- Compression/retention policy (`OQ-009`) keeps long-term DB footprint small.

## Operational Consequences
- Snapshot schema must be treated as versioned DTO contract with explicit migration/compatibility awareness.

## Conditions for Revisiting
- Exceptionally large enterprise schools producing multi-megabyte snapshots warranting compressed blob/object storage instead of inline PostgreSQL `JSONB`.
