# Diagram: High-Level Architecture

**Document Status:** `PROPOSED` (Corrected in Phase 2.1 — Zero direct DB-to-Browser flow)

## 1. Purpose
Illustrates the internal architecture of the **iSM Timetables** single-deployable Modular Monolith, clearly showing that **all** frontend reads/writes/exports route strictly through Spring Security and authorized application services to PostgreSQL — never directly from browser to database.

## 2. Mermaid Diagram

```mermaid
flowchart TD
    P["School Principal"] --> B["Web Browser"]
    B --> FE["React + TypeScript SPA"]
    FE <-->|"HTTPS REST JSON (Cookie Session + CSRF)"| SEC["Spring Security (AuthN, Session & Tenant Context)"]

    subgraph Monolith["Spring Boot Modular Monolith (Single Deployable Boundary)"]
        SEC --> API["REST Controllers & DTO Validation"]
        API --> APP["Authorized Application Services"]
        APP --> CFG["School Config Modules (School, Calendar, Structure, Teachers, Assignments, Rules)"]
        APP --> TT["Timetable Queries, Edits & Publication"]
        APP --> EXP["Reporting & Export (Excel / PDF / Print DTO)"]
        APP --> VAL_PRE["Pre-Generation Validator"]
        VAL_PRE --> JOB_SVC["Generation Job Service (Snapshot + Enqueue)"]
        WRK["Bounded Background Worker (In-Process)"] --> ADAPTER["Java Solver Adapter (Scheduling Domain Interfaces)"]
        ADAPTER --> SOLVER["OR-Tools CP-SAT Runtime (Native JNI Libraries)"]
        SOLVER --> VAL_IND["Independent Result Validator (Pure Java)"]
        VAL_IND --> CAND_SVC["Candidate Persistence Service"]
        APP --> AUD["Audit Module"]
    end

    CFG <-->|"JPA / SQL (Short TX)"| DB[("PostgreSQL (Domain Data, Config Revisions, Snapshots, Jobs, Versions, Audit)")]
    JOB_SVC -->|"TX1: Immutable Snapshot + QUEUED Job"| DB
    DB -->|"TX2: Claim w/ Lease (FOR UPDATE SKIP LOCKED)"| WRK
    CAND_SVC -->|"TX3: Fence Check + Save Verified Candidates"| DB
    TT <-->|"Atomic Publish / Query (Short TX)"| DB
    EXP -->|"Read-Only Queries"| DB
    AUD -->|"Append-Only Writes"| DB
    EXP -.->|"Streamed XLSX / PDF via API"| API
```

## 3. Step-by-Step Walkthrough
1. Browser loads the React SPA, which calls Spring Boot REST endpoints over HTTPS with server-side session cookies and CSRF tokens.
2. Spring Security authenticates the user and resolves authoritative `schoolId` membership from PostgreSQL.
3. Authorized application services route CRUD requests to the 7 initial code boundaries (12 logical modules) inside one Spring Boot deployable.
4. Pre-generation validation runs synchronously; valid configs write an immutable snapshot + `QUEUED` job row atomically into PostgreSQL (`TX1`).
5. An in-process bounded background worker claims the job (`TX2`, releasing the DB connection), invokes the Java solver adapter backed by the **native OR-Tools CP-SAT runtime**, validates results with the independent pure-Java validator, and commits verified candidates (`TX3`) with fencing checks.
6. Timetable queries, manual edits, publication swaps, and streamed Excel/PDF exports all flow strictly back through the API layer.

## 4. Component Responsibilities
- **React SPA:** UI state, forms, sticky spreadsheet grids, edits, polling, print preview. Zero direct DB access.
- **Spring Security / API:** Cookie session, CSRF, tenant context, DTO validation, RFC 9457 error responses.
- **Config / Timetable / Audit / Export Services:** Business rules, revision tracking, optimistic locking, streaming exports.
- **Worker + Solver + Independent Validator:** Bounded CPU-intensive scheduling decoupled from HTTP threads and DB transactions.
- **PostgreSQL:** Single persistence store holding domain data, immutable snapshots, persistent job queue, versions, and audit logs.

## 5. Key Design Decisions
- Single deployable **Modular Monolith** (7 top-level code boundaries: `identity`, `schoolconfig`, `generation`, `scheduler`, `timetable`, `reporting`, `audit`).
- **Zero direct frontend-to-DB communication**, zero external broker, zero external solver service initially.
- Framework-independent `scheduler` domain/adapter + isolated native OR-Tools runtime enables clean future worker extraction.

## 6. Failure Scenarios
- Solver crash or timeout impacts only the job worker lease — published timetables and HTTP CRUD remain available.
- Export memory spike is mitigated by streaming (`SXSSF`) and strict read-only queries.

## 7. Short Interview Explanation
*"It's a single-deployable Spring Boot modular monolith backed by one PostgreSQL database. Every browser read, write, timetable view, and export goes through Spring Security and authorized services — never directly to Postgres. Long-running OR-Tools solves are decoupled through a persistent Postgres job table, bounded worker, and independent validator."*
