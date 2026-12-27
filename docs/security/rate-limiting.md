# Rate Limiting & Resource Protection — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design — **All Numeric Limits Are Untested Proposed Defaults**)

---

## 1. Algorithm Comparison & Recommendation
| Algorithm | Memory | Burst Handling | Multi-Instance Note | Recommendation |
| --- | --- | --- | --- | --- |
| Fixed Window | Very low | Vulnerable to 2× edge burst | Needs shared store | Too spiky |
| Sliding Window Log | Higher | Smooth | Needs shared store | Good for small critical endpoints |
| **Token Bucket** | Low | Controlled burst + steady refill | In-memory single-node initially | **Recommended V1.0 baseline** (e.g., Bucket4j in-memory or lightweight Spring filter — no Redis required!) |

> **Single-Instance Limitation (Honest Note):** In-memory rate limits apply **per application instance**. If iSM Timetables scales to multiple API replicas in production, migrate counters to PostgreSQL-backed quotas (for low-frequency actions like generation) or Redis when justified by measured load — **do NOT add Redis in V1.0**.

---

## 2. Proposed Configurable Rate-Limit Policy (Shared School NAT Aware!)

Because multiple principals/teachers may share one school public IP address, **authenticated limits key primarily by `schoolId` / `userId`**, not IP alone!

| Action / Endpoint | Key Dimension | Proposed Default Limit | Additional Guard |
| --- | --- | --- | --- |
| `POST /auth/login` | `(normalizedEmail + IP)` & looser `IP` | `5 / min` per `(email, IP)` + `20 / min` per `IP` | Uniform `401`; temporary backoff |
| `POST /auth/register` | `IP` | `5 / hour` per `IP` | Anti-bot future option |
| `POST /auth/password-recovery` | `email` & `IP` | `3 / hour` per email + `10 / hour` per `IP` | Always returns `202`! |
| `GET /auth/csrf` | `IP` | `60 / min` per `IP` | Lightweight |
| `POST /generation-jobs` | `schoolId` | `10 / hour` per school (burst `2`) | **1 active job/school** + bounded global pool (`OQ-010`) |
| `GET /generation-jobs/{jobId}` | `userId` | `60 / min` per user | Client polls every `2–5 s` |
| Config / timetable writes | `schoolId` | `120 / min` per school | `If-Match` + payload `1 MB` cap |
| Excel/PDF exports | `schoolId` | `10 / min` per school (max `2` concurrent) | Streamed `SXSSF`; no DB TX open |
| Future `.xlsx` bulk imports *(V1.3)* | `schoolId` | `5 / hour` per school | Size + zip-ratio cap |

- **Exceeding Any Limit:** Returns **`429 Too Many Requests`** (`errorCode: "RATE_LIMIT_EXCEEDED"`) with **`Retry-After: <seconds>`** and safe RFC 9457 body.
- **Global Protection:** Reverse proxy request timeout + Tomcat max threads/connections + HikariCP bounded pool + CP-SAT bounded wall-time presets (`OQ-011`).
