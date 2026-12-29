# ADR-0011: Same-Origin Multi-Stage Container Deployment Topology

- **Status:** `PROPOSED` (Verified locally via isolated simulation in Phase F10.0; external hosting provider intentionally deferred.)
- **Date:** 2026-12-29

## Context

iSM Timetables must be deployable for public portfolio demonstration on a **₹0 budget** while running:
1. A Spring Boot Java 21 backend integrating native **Google OR-Tools CP-SAT** (`glibc`-linked JNI binaries), **Apache POI**, and **Apache FOP** with bundled Unicode/Devanagari fonts.
2. A React + Vite static SPA authenticated via server-side `JSESSIONID` cookies (`HttpOnly`, `SameSite=Lax`, `Secure` in HTTPS) and `XSRF-TOKEN` double-submit CSRF protection.
3. PostgreSQL 17 with Flyway `V1`–`V12` and split migrator/runtime roles.

## Decision

1. **Multi-stage glibc Java 21 backend image** (`eclipse-temurin:21-jdk-jammy` builder → `eclipse-temurin:21-jre-jammy` runtime), running as dedicated non-root user `ismapp` (`UID 10001`), with container-aware JVM memory caps leaving headroom for OR-Tools native C++ heap (`-XX:MaxRAMPercentage=55.0 -XX:MaxDirectMemorySize=64m`).
2. **Same-origin unprivileged Nginx frontend image** (`node:22-alpine` builder → `nginxinc/nginx-unprivileged:1.27-alpine`, `UID 101`), serving static SPA assets with `try_files` refresh fallback, security headers, and internal reverse proxy for `/api/` and `/actuator/health`.
3. **Internal-only database and API networking** — neither PostgreSQL nor backend publishes host ports in production-style Compose.
4. **Optional exact-origin CORS** only when `ALLOWED_FRONTEND_ORIGINS` is explicitly set (empty by default for same-origin deployments; never `*`).
5. **Defer external cloud provider selection** until exact container memory/CPU peaks are measured under constrained Docker limits.

## Consequences

- **Positive:** First-party cookies work cleanly without `SameSite=None` complexity; minimal attack surface (non-root, no `curl`, no exposed DB port, no `/actuator/*` beyond `/health`); reproducible Linux glibc execution matching OR-Tools requirements.
- **Trade-offs:** Higher memory footprint than a pure-CRUD API due to JVM + OR-Tools native memory + Apache FOP rendering; requires selecting a hosting tier meeting the measured minimum RAM threshold (documented in `docs/09-deployment.md`).
