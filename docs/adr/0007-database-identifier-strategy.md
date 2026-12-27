# ADR-0007: Database Identifier Strategy (Application-Generated UUIDv7)

- **Status:** `PROPOSED`
- **Date:** 2026-12-27

## Context
Every primary entity in **iSM Timetables** (schools, teachers, classes, jobs, snapshots, timetable versions) requires a stable, non-name-based identifier suitable for REST APIs, composite tenant foreign keys, and B-tree indexing in PostgreSQL.

## Problem
Should primary keys use `BIGINT IDENTITY`, random `UUIDv4`, time-ordered `UUIDv7`, or dual internal/public identifiers?

## Decision
Use **application-generated time-ordered `UUIDv7`** stored natively as PostgreSQL `uuid` (`16 bytes`) for entity primary keys. Identifiers are **never** treated as authorization evidence (`BR-002`).

## Alternatives Considered
1. **`BIGINT IDENTITY`:** Compact (`8 bytes`), fast sequential inserts. *Rejected* as sole external key because predictable sequential IDs leak entity counts and invite enumeration probing unless paired with a second `public_id` UUID column (extra index/column bloat).
2. **Random `UUIDv4`:** Non-enumerable, widely built-in. *Rejected* because purely random inserts fragment B-tree primary-key pages and worsen write amplification at scale.
3. **Dual `BIGINT` PK + `UUID` public ID:** Good compromise for extreme scale, *rejected* initially as unnecessary complexity/indirection for modest table sizes (`~2.2M` rows/yr across 100 schools).

## Official Compatibility Verification (Phase 3.1)
- **Java 21 LTS (`java.util.UUID`):** Supports v3 (`nameUUIDFromBytes`) and v4 (`randomUUID`) only — **no built-in UUIDv7 generator** in JDK 21.
- **Hibernate 7** *(Spring Boot 4.x baseline)*: Provides native **`@UuidGenerator(style = UuidGenerator.Style.VERSION_7)`** (RFC 9562) out-of-the-box — zero extra library required for JPA entity IDs!
- **Pending Verification:** Exact Hibernate minor version in chosen Spring Boot BOM; if non-JPA UUIDv7 generation is ever needed, evaluate a maintained generator library during scaffolding (do not invent dependency versions).

## Benefits
- Time-ordered prefix significantly improves B-tree locality over random `UUIDv4` (note: **does not eliminate all fragmentation** from updates, deletes, secondary indexes, or same-millisecond bursts).
- Non-sequential low bits avoid trivial URL enumeration.
- Pre-INSERT ID generation enables JDBC batching (`scheduled_lessons` + `scheduled_lesson_slots`).
- Compatible with native PostgreSQL `uuid` across PG 16/17/18 without DB-native `uuidv7()`.

## Disadvantages
- `16 bytes` vs `8 bytes` for `BIGINT` (negligible at early/medium SaaS scale).
- Requires a tiny vetted RFC 9562 UUIDv7 generator dependency or utility on Java 21 LTS.
- Embedded millisecond timestamp leaks approximate creation order (acceptable for non-secret internal UUIDs).

## Security Implications
- Do **not** rely on UUID obscurity for authorization — every request enforces server-derived `TenantContext` + membership checks.

## Performance Implications
- Substantially better index locality than random UUIDv4; modest `8 B`/row overhead vs `BIGINT` in indexes.

## Operational Consequences
- Standard native `uuid` formatting across PostgreSQL, Hibernate, Jackson, and TypeScript.
- Note on clock skew / timestamp disclosure: UUIDv7 embeds approximate millisecond creation time (acceptable for internal/non-secret IDs; monotonic sub-ms counter or random tail handles bursts within a millisecond).

## Conditions for Revisiting
- Measured multi-hundred-million-row table bloat where `8-byte` `BIGINT` index savings become material.
