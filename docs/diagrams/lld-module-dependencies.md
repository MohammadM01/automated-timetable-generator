# LLD Diagram: Module Dependency Graph

**Document Status:** `PROPOSED` (Phase 4 — Single Deployable Modular Monolith)

## 1. Purpose
Shows allowed compile-time dependencies across the **7 backend code boundaries** plus minimal `shared`, proving acyclic structure and strict isolation of `scheduler`.

## 2. Mermaid Diagram

```mermaid
flowchart TD
    IAM["identity"] --> AUD["audit"]
    CFG["schoolconfig"] --> IAM
    CFG --> AUD
    GEN["generation"] --> IAM
    GEN --> CFG
    GEN --> SCH["scheduler (Zero Spring / JPA / DB imports)"]
    GEN --> TT["timetable"]
    GEN --> AUD
    TT --> IAM
    TT --> CFG
    TT --> SCH
    TT --> AUD
    REP["reporting (Read-Only)"] --> IAM
    REP --> TT
    REP --> CFG
    IAM -.-> SH["shared (IDs, Values, Errors, Clock ONLY)"]
    CFG -.-> SH
    GEN -.-> SH
    SCH -.-> SH
    TT -.-> SH
    REP -.-> SH
    AUD -.-> SH
```

## 3. Walkthrough
- `shared` and `audit` are leaf modules.
- `scheduler` depends **only** on `shared` immutable IDs/values (never Spring/JPA/PostgreSQL).
- `generation` orchestrates `schoolconfig`, `scheduler`, and `timetable` without any module calling back into `generation`.
- `reporting` reads `timetable` and `schoolconfig` ports only — zero writes.

## 4. Design Decisions
- Single Spring Boot deployable — **no** microservice arrows implied.
- Future ArchUnit test enforces zero circular dependencies and forbids cross-module `persistence..` imports.

## 5. Failure Scenarios
- Accidental `scheduler` importing a JPA entity breaks the ArchUnit rule and prevents clean worker extraction.

## 6. Interview Explanation
*"All seven modules live in one deployable with strictly acyclic dependencies. `scheduler` and `audit` are leaves — zero Spring/JPA inside `scheduler` so we can lift it into a dedicated worker container whenever CPU load justifies it."*
