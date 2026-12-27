# ADR-0003: Google OR-Tools CP-SAT for Timetable Generation

- **Status:** `APPROVED` (Direction — **Proof of Concept Required Before Implementation**)
- **Date:** 2026-12-27

## Context
Generating a school-wide timetable with hard constraints (no teacher/class/room clashes, exact allocations, availability, breaks, mandatory double blocks, principal caps) and soft preferences (balanced workload, minimal gaps, subject spread) is an NP-hard combinatorial optimization problem.

## Problem
Which scheduling engine offers strong mathematical rigor, commercial-friendly licensing, zero licensing cost, and clean Java integration?

## Decision
Use **Google OR-Tools CP-SAT** via official Java Maven artifacts (`ortools-java` + platform-specific native runtime JARs), paired with a **pure-Java independent post-solver validator**.

## Alternatives Considered
1. **Custom Greedy / Backtracking Heuristic:** Zero external native dependencies. *Rejected* — brittle on tight real-world schools, struggles with mandatory double blocks and global soft optimization, and cannot prove infeasibility.
2. **Timefold / OptaPlanner (Metaheuristics):** Pure-Java constraint solver (no native C++ binaries). Worth knowing as a fallback, *not selected* because CP-SAT provides exact feasibility/infeasibility proofs, strong SAT/CDCL clause learning for tightly constrained timetabling, and active Google backing under Apache 2.0. *(No comparative benchmark has been performed.)*
3. **Commercial MIP Solvers (Gurobi, CPLEX):** Strong performance. *Rejected* — licensing fees violate the ₹0 development budget and complicate commercial SaaS redistribution.
4. **Separate Python OR-Tools Service:** Adds dual-language complexity and extra runtime hosting overhead prematurely.

## Benefits
- Open-source **Apache License 2.0** (compatible with commercial SaaS).
- Expressive integer/boolean modeling for blocks, sliding-window consecutive caps, and weighted objectives.
- Distinguishes proven `INFEASIBLE`, `OPTIMAL`, `FEASIBLE`, and wall-time `UNKNOWN` cleanly.
- Runs on CPU cores without GPU or paid external APIs.

## Disadvantages
- Ships C++ JNI native libraries (`.dll` / `.so`) requiring careful packaging (fat-JAR extraction risks) and `glibc` Linux base images (incompatible with pure Alpine `musl`).
- Windows dev requires Microsoft Visual C++ Redistributable (x64).
- Native memory lives outside the JVM heap (`-Xmx`), risking OOM on tight `512 MB` free-tier hosts.

## Security Implications
- Runs locally inside controlled process boundaries (zero school data sent to third-party solver APIs).
- Maliciously huge/unbounded inputs must be capped by pre-validation limits and solver wall-time budgets.

## Performance Implications
- No benchmarks run yet; scales strongly with CPU cores and constraint tightness. Requires dedicated PoC (`BM-01`–`BM-06` in `docs/02-capacity-estimation.md`).

## Operational Consequences
- Docker runtime image must use a `glibc`-based JDK 21 image (e.g., `eclipse-temurin:21-jre-jammy`), not Alpine.
- Must validate native library extraction inside Spring Boot packaging during the PoC phase.

## Conditions for Revisiting
- Severe JNI/packaging instability on target Java 21 / Linux deployment images after PoC.
- Measured inability to meet target solve quality/time on large schools (evaluate Timefold/OptaPlanner or hybrid decomposition if needed).
