# iSM Timetables

**iSM Timetables** is a commercial, multi-tenant school timetable generation and academic scheduling SaaS platform designed to automate school-wide timetable creation, eliminate scheduling conflicts, and optimize teacher workloads.

> **Current Status:** Phase 8 backend foundation implemented (`backend/` Spring Boot 4.2.1 + Maven Wrapper + Flyway `V1` + Testcontainers + `infrastructure/` PostgreSQL 17.12 Docker Compose). Business modules, frontend, and production scheduling remain planned/proposed.

## Problem Statement

Preparing a school timetable manually takes days or weeks of fragile spreadsheet adjustments. Even small changes — a teacher's part-time availability, a mandatory double practical lesson, or a principal's administrative free time — trigger cascading teacher, class, and room clashes across the entire school. Existing desktop-first tools often add operational friction around sharing, versioning, audits, and multi-school administration.

## Product Vision

Provide schools with a reliable, cloud-ready academic scheduling workspace where a school principal can configure school calendars, subjects, teachers, and rules, generate conflict-free timetable alternatives using constraint programming, compare and verify results independently, publish versioned schedules, and export print-ready timetables — all within a tenant-isolated SaaS architecture built for long-term commercial operation.

## Intended Users

- **Primary (Initial Release):** School Principal — configures the school, staff, classes, teaching rules, and publishes approved timetables.
- **Future Releases:** School administrators, timetable coordinators, teachers, students, parents, and platform administrators.

## Planned Capabilities

- School configuration, dynamic academic years, terms, standards, and divisions.
- Principal teaching workload and guaranteed administrative free-time rules.
- Flexible daily period layouts, breaks, assembly periods, and holidays.
- Subject lesson-block requirements (single, double, and future triple lessons) with strict total-period validation.
- Teacher profiles, availability windows, daily/weekly caps, and teaching assignments.
- Asynchronous whole-school timetable generation powered by **Google OR-Tools CP-SAT**.
- Independent post-solver verification before any timetable can be published.
- Multiple candidate comparison, manual editing with live conflict detection, locking, and version history.
- Excel bulk import/export (Apache POI), PDF generation, and A3/A4 browser printing.
- Future modules: teacher absence and substitution management, combined/split classes, room scheduling, subscription billing, and AI-assisted configuration.

## Scheduling Approach

School timetabling is modeled as a constrained combinatorial optimization problem using **Google OR-Tools CP-SAT**:

- **Hard constraints** (zero-tolerance): no teacher, class, or room clashes; exact weekly allocations; availability and break boundaries; mandatory consecutive lesson blocks; principal and teacher capacity caps.
- **Soft constraints** (weighted preferences): balanced daily workload, minimal unnecessary gaps, subject spread across days, preferred time slots, and minimal disruption during regeneration.
- **Independent validation:** Every candidate produced by the solver is verified by a separate deterministic validator prior to storage and publication.
- **Immutable snapshots:** Each generation job operates on a frozen snapshot of school configuration so concurrent edits never corrupt in-progress runs.

## High-Level Architecture (Proposed)

iSM Timetables is designed as a **Modular Monolith** with strict domain boundaries, PostgreSQL persistence, and bounded asynchronous scheduling execution — avoiding premature microservices while keeping the scheduling engine extractable into dedicated workers as demand grows.

```mermaid
flowchart LR
    Principal["School Principal"] --> Browser["Web Browser"]
    Browser --> Frontend["React + TypeScript SPA"]
    Frontend -->|"REST / HTTPS"| Api["Spring Boot Modular Monolith"]
    Api --> Security["Spring Security (Auth & Tenant Context)"]
    Security --> Modules["Domain Modules"]
    Modules --> Db[("PostgreSQL")]
    Modules -->|"Immutable Snapshot + Job"| Jobs[("Persistent Generation Jobs")]
    Worker["Bounded Background Worker"] -->|"Claim Job"| Jobs
    Worker --> Solver["OR-Tools CP-SAT Solver"]
    Solver --> Validator["Independent Validator"]
    Validator -->|"Verified Candidates"| Db
    Modules --> Exports["Excel / PDF / Print Export"]
```

## Planned Technology Stack

| Layer | Planned Technologies |
| --- | --- |
| Backend | Java 21 LTS, Spring Boot, Spring Security, Spring Data JPA, Hibernate, Maven Wrapper, Bean Validation, OpenAPI / Swagger |
| Database | PostgreSQL, Flyway migrations (shared schema, school-level tenant isolation) |
| Scheduling | Google OR-Tools CP-SAT (Java integration), independent validator, bounded async job runner |
| Frontend | React, TypeScript, Vite, Tailwind CSS 4.1.x (`@tailwindcss/vite`), shadcn/ui, TanStack Query/Table/Virtual, Zustand, React Hook Form, Zod, Axios, Lucide React, Recharts, Motion for React, dnd-kit |
| Reporting | Apache POI (Excel), print-optimized HTML, PDF library (pending review) |
| Testing | JUnit 5, Mockito, Spring Boot Test, Testcontainers, Playwright |
| Infrastructure | Docker, Docker Compose, GitHub Actions, Spring Boot Actuator, Micrometer |

Exact dependency versions will be finalized after compatibility verification and an OR-Tools proof of concept.

## Local Development Quick Start (Backend Foundation)

See [backend/README.md](backend/README.md) and [infrastructure/README.md](infrastructure/README.md) for complete setup instructions, Java 21 activation, Docker Compose PostgreSQL startup, Maven Wrapper commands, Testcontainers verification, and database role details.

```powershell
# 1. Start local PostgreSQL (after copying infrastructure/.env.example -> .env with random passwords)
docker compose -p ism-timetables -f infrastructure/compose.yaml --env-file infrastructure/.env up -d --wait

# 2. Verify backend (requires Java 21 active in shell + Docker Desktop running)
cd backend
.\mvnw.cmd -B verify

# 3. Run packaged backend locally
cd ..
.\infrastructure\start-local-backend.ps1
```

## Documentation Navigation

- [AGENTS.md](AGENTS.md) — Repository rules and engineering conventions
- [Project Overview](docs/00-project-overview.md) — Product vision, domain terminology, scope, and risks
- [Requirements Specification](docs/01-requirements.md) — Functional, non-functional, business rules, constraints, acceptance criteria, and edge cases
- [Capacity Estimation](docs/02-capacity-estimation.md) — Reference workloads, modeling math, storage growth, and benchmark plan
- [High-Level Design (HLD)](docs/03-hld.md) — End-to-end architecture, job lifecycle, consistency, security, and scalability
- [Database Design](docs/04-database-design.md) — Proposed 33-table PostgreSQL schema, constraints, indexes, concurrency, tenancy, and ERDs
- [Low-Level Design (LLD)](docs/05-low-level-design.md) — Proposed Java 21 package structure, classes, scheduling engine contract, validator, concurrency, and testability
- [REST API Contracts](docs/06-api-contracts.md) & [OpenAPI 3.1.1 Spec](docs/api/openapi.yaml) — Proposed 80-operation V1.0 contract, RFC 9457 errors, async generation, and traceability
- [Security Architecture](docs/08-security.md) — Proposed Spring Security sessions, SPA CSRF, tenant authorization matrix, STRIDE/OWASP threat model, and 66 planned tests
- [Domain Boundaries](docs/architecture/domain-boundaries.md) — Logical modules, ownership, and forbidden dependencies
- [End-to-End User Flow](docs/architecture/end-to-end-user-flow.md) — Complete 30-stage principal journey with sequence diagrams
- [Scheduling Engine Architecture](docs/architecture/scheduling-engine.md) — CP-SAT modeling, worked example, validation, and diagnostics
- [Multi-Tenancy Architecture](docs/architecture/multi-tenancy.md) — School isolation model and defense-in-depth
- [Architecture Diagrams](docs/diagrams/system-context.md) — System context, HLD, auth, config, generation, job lifecycle, publication, and failure recovery diagrams
- [Architecture Decision Records (ADRs)](docs/adr/README.md) — Key architectural decisions and trade-offs

## Development Roadmap Overview

- **Foundation (Current):** Governance, requirements, capacity model, HLD, ADRs, and diagrams.
- **Next:** Environment alignment (Java 21 LTS + Docker engine), database design, LLD, API contracts, and OR-Tools PoC.
- **V1.0:** Whole-school timetable generation, verification, publication, and essential Excel/print exports.
- **V1.1–V1.3:** Advanced constraints, interactive editing, substitutions, rooms, analytics, and bulk imports.
- **V2.0+:** Commercial SaaS billing, AI-assisted rule configuration, what-if simulation, and broader academic operations.

## License

This repository currently carries the [MIT License](LICENSE) (`Copyright (c) 2026 MohammadM01`). Commercial licensing terms are subject to ongoing project-owner review.
