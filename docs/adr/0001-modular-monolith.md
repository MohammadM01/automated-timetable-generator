# ADR-0001: Modular Monolith Architecture

- **Status:** `APPROVED` (Architecture Direction) / `PROPOSED` (Physical Package Grouping)
- **Date:** 2026-12-27

## Context
**iSM Timetables** is a commercial multi-tenant SaaS built incrementally by a small engineering team on a ₹0 development budget, combining standard relational CRUD with CPU-intensive timetable solving.

## Problem
How should backend responsibilities be structured so the system remains simple to develop, test, and deploy today while allowing CPU-heavy scheduling workers to scale independently in the future?

## Decision
Build the backend as a single deployable **Spring Boot Modular Monolith** with strict domain-oriented module boundaries and a framework-independent Java **Scheduling Engine** boundary (Java scheduling domain + Java solver adapter wrapping the **native OR-Tools CP-SAT runtime** + independent pure-Java validator) containing zero Spring, JPA, or database dependencies.

## Alternatives Considered
1. **Microservices from Day 1:** Separate Auth, School Config, Solver, and Reporting services communicating over HTTP/Kafka. *Rejected* — premature distributed failure modes, network latency, extra hosting cost, and heavy operational overhead for a small team.
2. **Flat Layered Monolith (`controllers/`, `services/`, `repositories/`):** *Rejected* — erodes domain boundaries over time and makes extracting the scheduling engine harder later.
3. **Separate Python Scheduling Service:** *Rejected for now* — introduces dual-language CI/CD, extra container cost on ₹0 budget, and cross-process serialization without proven benefit over OR-Tools Java bindings.

## Benefits
- Single artifact to build, test, debug, and deploy locally or in Docker.
- Native ACID transactions across configuration, snapshot capture, and publication.
- Clean extraction seam: `Scheduling Engine` consumes immutable snapshot DTOs and returns pure candidate DTOs.

## Disadvantages
- API requests and in-process CP-SAT solves share the same JVM heap and host CPU until workers are extracted.
- Module discipline relies on code reviews/architecture tests rather than network boundaries.

## Security Implications
- Smaller attack surface (no inter-service network endpoints to secure initially).
- Tenant context flows uniformly inside one request lifecycle.

## Performance Implications
- Zero inter-service serialization latency for CRUD and pre-validation.
- **Risk:** Unbounded solver threads could starve HTTP threads; mitigated by bounded worker pool limits and time budgets.

## Operational Consequences
- Simple local Docker Compose (app + PostgreSQL) and simpler CI/CD.
- Requires disciplined package boundaries and explicit documentation (`docs/architecture/domain-boundaries.md`).

## Conditions for Revisiting
- Measured CPU/RAM contention where timetable generation degrades HTTP p95 latency even with bounded pools.
- Multiple independent teams owning separate release cadences.
- Need to scale scheduling workers elastically across dedicated multi-core compute instances.
