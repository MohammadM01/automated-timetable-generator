# AGENTS.md — iSM Timetables

Repository-level engineering guidelines for AI coding agents working on **iSM Timetables**. This file is always active for this workspace and stays strictly safe for a public repository (no secrets, machine paths, private notes, or internal sales plans).

---

## A. Product Identity

- **Official Name:** `iSM Timetables` (preserve exact spelling and capitalization).
- **Category:** Commercial multi-tenant school timetable generation and academic scheduling SaaS platform.
- **Primary User (Initial Release):** School Principal (manages school configuration, teachers, classes, scheduling rules, and published timetables).
- **Repository Stage:** Design and foundation documentation. No application code is implemented yet unless later phases explicitly add it.

## B. Approved Technical Direction

- **Architecture:** Modular Monolith, multi-tenant SaaS, PostgreSQL-backed persistence, bounded asynchronous scheduling jobs, isolated scheduling engine (future worker extraction possible when justified by measured load).
- **Backend:** Java 21 LTS, Spring Boot, Spring Security, Spring Data JPA, Hibernate, Maven Wrapper (`mvnw`), Bean Validation, REST APIs, OpenAPI / Swagger.
  - Because developer machines may hold another active JDK on global `PATH` (for unrelated projects), **never** alter global `PATH` or persistent `JAVA_HOME`. Activate Java 21 **process-locally** inside the same shell invocation as `java`/`javac`/`mvn` (e.g., in PowerShell: `$env:JAVA_HOME = '<local-jdk-21-dir>'; $env:Path = "$env:JAVA_HOME\bin;$env:Path"`), and enforce Java 21 in future `pom.xml` via `maven-enforcer-plugin` / compiler release `21`. Never commit machine-specific JDK paths.
- **Database:** PostgreSQL, Flyway migrations, shared schema with school-level tenant isolation initially.
- **Scheduling:** Google OR-Tools CP-SAT via Java integration, independent post-solver validation, configurable time limits, immutable generation input snapshots.
- **Frontend:** React, TypeScript, Vite, **Tailwind CSS 4.1.x**, `@tailwindcss/vite`, shadcn/ui, TanStack Query, TanStack Table, TanStack Virtual, Zustand, React Hook Form, Zod, Axios, Lucide React, Recharts, Motion for React, dnd-kit.
  - Do **not** add a separate PostCSS configuration.
  - Do **not** explicitly install Autoprefixer.
  - Do **not** use Tailwind CSS v3 config conventions (`tailwind.config.js`).
- **Reporting:** Apache POI (Excel), print-optimized HTML, PDF library pending compatibility/maintenance/licensing review.
- **Testing:** JUnit 5 (or Spring Boot-compatible version), Mockito, Spring Boot Test, Testcontainers, Playwright.
- **Infrastructure:** Docker, Docker Compose, GitHub Actions, Spring Boot Actuator, Micrometer.
- **Deferred (Do Not Add Unjustified):** Microservices, Kafka, Redis, Kubernetes, separate Python scheduling service.

## C. Modular Architecture Boundaries

Follow domain-oriented module boundaries documented in `docs/architecture/domain-boundaries.md`. Modules communicate through explicit public facades/services or application events — never by bypassing another module's repositories or tables. Prevent circular dependencies.

## D. Project Organization

Planned top-level structure (create directories only in authorized phases):

- `docs/` — Public engineering docs (`00-`–`03-`, `architecture/`, `diagrams/`, `adr/`).
- `backend/` — Spring Boot Modular Monolith (future phase).
- `frontend/` — React + Vite + TypeScript SPA (future phase).
- `infrastructure/` — Local Docker Compose and CI/deployment assets (future phase).
- `notes/` — Local private Obsidian notes (**gitignored**; absence on another machine must never block development).

## E. Coding Conventions

- Prefer clear, idiomatic Java 21 (records for immutable DTOs/value objects where appropriate, explicit nullability, shallow nesting, early returns).
- Prefer strict TypeScript (`strict: true`, no unjustified `any`).
- Keep functions cohesive and focused; avoid premature abstractions and speculative frameworks.
- Never introduce unrelated refactors during a focused phase.

## F. Naming Conventions

- **Java:** PascalCase classes/records/enums, camelCase methods/fields, lowercase package segments.
- **Database:** `snake_case` tables/columns, singular or consistent plural convention locked in database design phase, explicit constraint names (`pk_`, `fk_`, `uq_`, `ck_`, `ix_`).
- **REST APIs:** Noun-oriented plural paths under `/api/v1/...`, kebab-case path segments, camelCase JSON fields.
- **Frontend:** PascalCase React components, camelCase hooks (`useXxx`) and utilities, kebab-case file names unless component convention dictates otherwise.

## G. Domain-Oriented Package Conventions

- Organize backend code by domain module first, then layer inside each module (e.g., `api`, `application`, `domain`, `infrastructure`) rather than giant global `controllers/` or `services/` buckets.
- Keep solver model construction and independent validation decoupled from Spring MVC, HTTP, and JPA entities.

## H. Dependency Management

- Prefer Spring Boot-managed dependency versions (BOM) where available.
- Pin exact versions for non-managed libraries (e.g., OR-Tools, Tailwind CSS `4.1.x`, `@tailwindcss/vite`).
- Do not adopt alpha, beta, milestone, RC, or snapshot dependencies without explicit approval.
- Verify license compatibility (Apache 2.0, MIT, BSD, etc.) and active maintenance before adding dependencies.

## I. Scheduling Correctness Requirements

- Never bypass hard constraints or silently convert hard constraints into soft preferences.
- Never treat a solver timeout as proof of infeasibility; distinguish `INVALID_INPUT`, `INFEASIBLE`, `TIMED_OUT` (with/without incumbent), `SOLVER_ERROR`, `FAILED`, `CANCELLED`, `FEASIBLE`, and `OPTIMAL`.
- Every generated candidate must pass an **independent** post-solver validator before becoming eligible for publication.
- Never publish a timetable containing any hard constraint violation.
- Validate lesson block totals explicitly (never silently drop odd remaining periods).
- Use unique internal IDs for teachers/classes/subjects — never display names.

## J. Database Migration Rules

- Flyway migrations are append-only once applied to shared environments; never edit released migration scripts.
- Use explicit versioned naming (`V1__description.sql`).
- Keep `spring.jpa.hibernate.ddl-auto=validate` outside throwaway unit experiments.
- Enforce critical invariants (foreign keys, uniqueness, tenant scoping, non-negative counts) in PostgreSQL constraints, not only in Java code.

## K. Multi-Tenant Data Isolation

- The **School** is the tenant boundary.
- **Never trust a client-supplied `schoolId` / `tenantId` as authorization evidence.** Resolve authorized school membership strictly from the authenticated security context and database membership records.
- Every tenant-owned query, mutation, unique constraint, background job, export, and audit event must enforce tenant scoping.
- Reject cross-tenant entity references explicitly (both in application validation and schema design).

## L. Authentication and Authorization Requirements

- Default deny on all non-public endpoints.
- Store passwords only with strong adaptive hashing (e.g., Argon2id or bcrypt via Spring Security).
- Protect against CSRF (when cookie sessions are used), session fixation, IDOR, injection, and brute-force attacks.
- Never weaken security checks, disable auth, or widen CORS to make tests pass.

## M. API Design Principles

- Use DTOs for all request/response boundaries — never expose JPA entities directly.
- Validate inputs strictly with Bean Validation (backend) and Zod (frontend).
- Support idempotency keys for state-changing long-running actions (e.g., generation requests, publication).
- Use pagination and bounded limits on collection endpoints.
- Document endpoints with OpenAPI / Swagger when backend APIs are implemented.

## N. Error-Handling Expectations

- Use structured, consistent API error responses (e.g., RFC 9457 `ProblemDetail`) with correlation IDs.
- Return safe user-facing messages; never leak stack traces, SQL queries, secrets, or cross-tenant existence signals.
- Distinguish validation errors, authorization failures, conflicts/stale versions, infeasibility, and unexpected faults.

## O. Transaction Management Principles

- Keep database transactions short and deterministic.
- **Never hold a database transaction open while running the CP-SAT solver or generating large exports.**
- Use optimistic locking (`@Version`) for concurrent editable aggregates (configuration, timetable drafts, publication pointers).
- Ensure timetable publication swaps the active version atomically so a failed publish preserves the prior published timetable.

## P. Concurrency and Background Job Requirements

- Persist generation jobs and immutable input snapshots in PostgreSQL — never rely exclusively on in-memory state.
- Bound worker pool concurrency globally and enforce per-tenant concurrency limits.
- Use explicit ownership/lease metadata and stale-worker fencing so crashed or timed-out workers cannot overwrite newer state.
- Support cooperative cancellation and controlled retries only for transient infrastructure failures (never blind retries of invalid input or proven infeasibility).

## Q. Testing Requirements

- Unit test domain invariants, lesson block validation, feasibility checks, and the independent timetable validator thoroughly.
- Integration test persistence, Flyway migrations, tenant isolation, and concurrent job claiming against real PostgreSQL (Testcontainers).
- Test solver feasibility, infeasibility, timeout handling, and cancellation in bounded automated suites.
- Add end-to-end tests (Playwright) for critical user workflows once UI implementation begins.
- Never claim tests passed without running them and reporting exact evidence.

## R. Performance Expectations

- Avoid N+1 queries and unbounded result fetches.
- Stream large Excel imports/exports rather than loading entire workbooks into heap unnecessarily.
- Benchmark solver behavior against realistic synthetic fixtures before claiming capacity or throughput numbers.

## S. Logging and Observability

- Use structured logging with correlation/request IDs and `jobId` (and non-PII tenant reference IDs).
- Never log passwords, tokens, session cookies, API keys, or sensitive school records.
- Expose health/readiness endpoints via Spring Boot Actuator and key solver/job metrics via Micrometer once implemented.

## T. Secret Protection

- Never commit `.env` files, credentials, private keys, certificates with private keys, DB dumps, or real school spreadsheets/exports.
- Only commit sanitized templates (e.g., `.env.example`).
- Verify `.gitignore` protects private directories before generating sensitive or local-only files.

## U. Financial Restrictions

- Current development budget is **₹0** (no credit card, no paid subscriptions, no trial-only permanent dependencies).
- Do not introduce paid SaaS, cloud hosting, AI APIs, or payment-processing charges without explicit project-owner approval.

## V. GitHub Desktop-Only Workflow

- **Never execute any Git command** (including read-only commands such as `git status`, `git diff`, or `git log`).
- Never inspect `.git/` internals.
- Never create commits, switch branches, or push to remotes. All Git operations are performed manually by the project owner in GitHub Desktop.

## W. Public Documentation Responsibilities

- Keep `docs/` synchronized whenever requirements, ADRs, APIs, domain boundaries, or job states change.
- Clearly label documentation statuses: `PROPOSED`, `APPROVED`, `IMPLEMENTED`, `LOCALLY VERIFIED`, `PRODUCTION VERIFIED`, `DEFERRED`, `DEPRECATED`.
- Never link public documentation to private `notes/`.
- Never claim a proposed architecture is already implemented.

## X. Private Learning Notes Responsibilities

- Local private notes under `notes/` (gitignored) hold learning explanations, interview prep, competitor research, and engineering journals.
- Never store credentials or real school PII in `notes/` either.
- If `notes/` is absent in another checkout, continue normal development using `docs/` and `AGENTS.md`.

## Y. Project Context Restoration Instructions

Before starting any new implementation phase, agents should read:
1. `AGENTS.md` (this file).
2. `docs/00-project-overview.md` and relevant sections of `docs/01-requirements.md`.
3. `docs/03-hld.md` and relevant files under `docs/architecture/` and `docs/adr/`.
4. Existing implementation files for the target module (once created).
5. `notes/00-Project-Context.md` and `notes/08-Project-Progress.md` **if present locally**.

## Z. Completion and Reporting Requirements

At the end of every phase:
- List files created, modified, and deleted.
- Summarize validation/tests actually run and exact outcomes (explicitly mark anything `UNVERIFIED`).
- Document remaining risks, blockers, and open owner decisions.
- Confirm zero unauthorized actions (no Git commands, no secrets exposed, no unapproved dependencies).

---

## Permanent Non-Negotiable Rules

1. Never execute Git commands.
2. Never create commits automatically.
3. Never modify unrelated projects.
4. Never expose secrets.
5. Never delete existing data without authorization.
6. Never reset persistent databases without authorization.
7. Never add paid infrastructure without approval.
8. Never silently change the approved technology stack.
9. Never claim unverified functionality is working.
10. Never publish real school data.
11. Never bypass scheduling correctness checks.
12. Never trust client-supplied tenant ownership.
13. Never weaken security to make tests pass.
14. Never claim a proposed architecture is implemented.
15. Never introduce unrelated changes during a focused phase.

---

## AA. Permanent Fast Execution & Verification Strategy

Effective immediately for all future sessions on **iSM Timetables**:

1. **Fast Development Workflow**
   - Run targeted Maven tests (`-Dtest=...`) for affected modules.
   - Run ArchUnit architecture tests when module boundaries change.
   - Run relevant integration tests for database/migration changes.
   - Run focused Playwright tests for affected workflows.
   - Reuse existing seeded isolated review environments, compatible builds, and running services.
   - Run independent tasks concurrently where safe; prefer incremental builds over clean rebuilds.
   - Avoid repetitive repository analysis and redundant file reads.

2. **Full Regression Strategy**
   - Reserve complete `mvnw -B verify` executions for: major architecture changes, major release milestones, before public deployment, significant cross-module changes, or explicit user requests.
   - Never remove, disable, or weaken existing tests. Keep expensive solver benchmarks separate from routine dev verification where practical.

3. **Engineering Standards (Incremental Updates)**
   - Continue updating HLD/LLD, ADRs, database design/migrations, OpenAPI docs, security/tenant isolation, concurrency/transaction correctness, performance measurements, private Obsidian notes, and interview Q&As incrementally alongside implementation.

4. **Execution Rules**
   - Avoid unnecessary retries and brittle selectors; reuse established environment config and avoid unnecessary dependency downloads.
   - Do not repeat successful verification unnecessarily; keep progress messages concise; report genuine blockers immediately.
   - Preserve existing user databases. No Git commands. No paid services.

5. **Reporting**
   - Keep completion reports **under 250 words**: implemented functionality, actual test counts, performance results, remaining limitations, deferred regression tests, and suggested GitHub Desktop commit summary.
