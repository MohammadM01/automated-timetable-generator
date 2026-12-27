# Project Overview — iSM Timetables

**Document Status:** `PROPOSED` (Foundation Phase)  
**Product Name:** iSM Timetables  
**Category:** Multi-tenant SaaS — School Timetable Generation and Academic Scheduling  
**Primary Benchmark:** aSc TimeTables (commercial reference only; fully original design and implementation)

---

## 1. Product Definition

**iSM Timetables** is a cloud-oriented, multi-tenant Software-as-a-Service (SaaS) platform that enables schools to model their academic structure, teaching staff, scheduling rules, and institutional constraints, and automatically generate verified, conflict-free school timetables using constraint programming.

In its initial release, **iSM Timetables** focuses on empowering the **School Principal** to prepare, compare, refine, publish, and export whole-school timetables for a single school while running on an architecture designed from day one to isolate multiple independent schools safely.

---

## 2. Business Problem

School timetable construction is one of the highest-friction recurring operational tasks in K–12 institutions:

- **Manual effort:** Preparing or adjusting a timetable for 20+ classes and 40+ teachers manually in spreadsheets or on paper commonly takes days or weeks.
- **Cascading conflicts:** Moving a single lecture to accommodate a part-time teacher or laboratory frequently introduces hidden double-bookings for another teacher or class.
- **Complex institutional rules:** Real schools require principal administrative free periods, mandatory double practical lessons, daily subject limits, variable period counts across weekdays, and staggered breaks.
- **Fragile versioning and sharing:** Spreadsheets lack atomic publication, immutable history, conflict validation, and safe collaboration across staff.
- **Commercial gap:** Legacy desktop tools deliver strong solving power but often carry steep operational friction for web-based administration, multi-tenant SaaS delivery, auditability, and modern UX.

---

## 3. Target Audience & User Personas

### Primary Persona (Initial Release)

| Persona | Role | Goals | Pain Points |
| --- | --- | --- | --- |
| **School Principal** | Primary decision-maker and sole management user in V1.0 | Configure school rules quickly, protect personal administrative time, generate clash-free balanced timetables, compare options, publish confidently, and print/export clean sheets. | Spends excessive time balancing spreadsheets, fears hidden clashes on day one of term, needs clarity when a rule set is impossible to solve. |

### Future Personas (Post-V1.0)

- **Timetable Coordinator / School Administrator:** Delegated configuration, editing, and daily substitution management.
- **Teacher:** Read-only access to personal schedule, workload summary, and substitution alerts.
- **Student / Parent:** Read-only access to published class schedules and daily changes.
- **Platform Administrator:** SaaS tenant support, billing oversight, quota management, and system health (without unrestricted access to private school data).

---

## 4. Product Vision & Core Value Proposition

- **Vision:** Make conflict-free, fair, and professionally formatted school scheduling accessible to every school through a modern browser-based SaaS platform.
- **Core Value Proposition:**
  1. **Correctness by construction and verification:** CP-SAT constraint solving paired with an independent post-solver validator guarantees zero published hard-constraint clashes.
  2. **Principal-first workflow:** Captures the principal's dual administrative/teaching constraints explicitly at onboarding instead of treating them as an afterthought.
  3. **Explained feasibility:** Clear pre-generation checks distinguish data mistakes from genuine impossibilities and timeouts.
  4. **Controlled evolution:** Immutable snapshots, versioned timetables, draft/published separation, and auditability make term-time changes safe.
  5. **Ready-to-share outputs:** Styled Excel workbooks, PDF documents, and A3/A4 print layouts reduce administrative formatting work.

---

## 5. Real-World Scheduling Challenges

- Mixed weekday schedules (e.g., shorter Saturdays or half-days alongside full weekdays).
- Principal teaching limits (zero periods, exact weekly targets, guaranteed administrative blocks).
- Mandatory multi-period lesson blocks (e.g., 7 weekly periods = 2 double lessons + 3 single lessons) that must not cross breaks or day boundaries.
- Part-time and visiting teachers with narrow availability windows.
- Apparent teacher-period surplus that still produces local infeasibility due to subject qualifications, unavailability, or peak-slot contention.
- Balancing subject spread across days and avoiding heavy fatigue (e.g., too many consecutive teaching periods or difficult subjects last period).
- Term-time disruption: teacher absences, substitutions, locked lessons, and minimal-change regeneration.

---

## 6. System Scope

### Initial Release Boundary (V1.0 — "Initial")

- Single-school operational workflow running on a multi-tenant isolated architecture.
- School registration, authentication, and principal account management.
- School calendar configuration (working days, per-day period counts, breaks, assembly, holidays).
- Principal teaching and administrative free-time configuration (modeled as a teacher when teaching).
- Dynamic standards, divisions, class sections, subjects, lesson block specs, teachers, availability, and teaching assignments.
- Pre-generation feasibility and completeness validation.
- Asynchronous CP-SAT timetable generation using immutable input snapshots.
- Independent post-solver hard-constraint validator.
- Multiple candidate generation (when distinct valid solutions exist within budget), scoring, comparison, draft approval, atomic publication, and version history.
- Essential manual edits (lecture swaps, locking) with backend validation, conflict detection, and live grid views (master, class, teacher, free-teacher).
- Essential Excel exports (Apache POI) and A3/A4 print-optimized views (plus PDF subject to library validation).

### Future Product Expansion (Advanced / Future)

- Full Excel bulk import wizards and rich analytics dashboards.
- Automatic teacher absence and substitution management.
- Combined classes, split student groups, student electives, team teaching, and laboratory/room capacity optimization.
- Multiple shifts, alternating weeks (A/B), multiple buildings, and travel-time constraints.
- Multi-role portals (coordinators, teachers, students, parents), read-only sharing, mobile/offline access, and multilingual UI.
- Commercial subscription billing (Razorpay), feature entitlements, email notifications, and AI-assisted rule configuration / what-if simulation.

---

## 7. Main User Journeys

1. **Onboarding & Setup:** Principal registers school → logs in → configures timezone, working days, period layouts, and breaks → sets principal teaching rules → adds standards/divisions, subjects/blocks, teachers/availability, and teaching assignments.
2. **Validation & Generation:** Principal triggers pre-generation check → resolves missing assignments or impossible caps → launches timetable generation → tracks persistent job progress → reviews feasible candidates and quality scores.
3. **Review, Edit & Publish:** Principal inspects class/teacher/master grids → compares alternatives → optionally applies small validated manual swaps or locks → publishes the selected version atomically.
4. **Export & Share:** Principal downloads master/class/teacher Excel workbooks, generates print-ready A3/A4 layouts or PDFs, and distributes schedules to staff.
5. **Safe Regeneration (Iterative):** Principal adjusts a teacher's unavailability or locks selected lessons → creates a new generation job against the updated configuration → compares against the currently published version before replacing it.

---

## 8. Domain Terminology

| Term | Definition |
| --- | --- |
| **School** | An independent educational institution; also serves as the **Tenant** isolation boundary. |
| **Tenant** | A single customer school whose data, jobs, users, and exports are strictly isolated from all other schools. |
| **Academic Year** | A school's annual instructional cycle (e.g., 2026–2027) scoping standards, classes, assignments, and timetables. |
| **Term** | A subdivision of an academic year (e.g., Term 1, Semester 1) with its own active timetable period if configured. |
| **Standard** | A grade/year level (e.g., `Standard V`, `Grade 8`) holding shared default subject requirements. |
| **Division** | A parallel section label within a standard (e.g., `G1`, `G2`, `G3`, `A`, `B`). |
| **Class Section** | The concrete scheduling unit combining a Standard and a Division (e.g., `V-G1`, `V-G2`, `V-G3`). |
| **Subject** | A curriculum course (e.g., Mathematics, Science Lab) with code, color, and scheduling attributes. |
| **Teacher** | A staff record capable of teaching eligible subjects/standards, identified by an internal unique ID (never display name). |
| **Principal** | The primary administrative user account of a school who may optionally hold a linked **Teacher** record when teaching. |
| **Teaching Assignment** | The explicit link allocating a teacher, subject, class section, and weekly period count within an academic year. |
| **Period** | A numbered daily instructional or non-instructional unit within the school bell schedule (e.g., Period 1, Recess). |
| **Time Slot** | A specific `(dayOfWeek, periodIndex)` coordinate in the weekly schedule (distinguishing schedulable vs. blocked/break slots). |
| **Break** | A non-instructional interval (assembly, recess, lunch) that lessons cannot occupy and consecutive blocks cannot cross. |
| **Lesson** | One scheduled single-period occurrence of a teaching assignment placed into a time slot. |
| **Double Lesson** | A mandatory 2-period consecutive block of the same teaching assignment on the same day without crossing a break. |
| **Weekly Requirement** | Total weekly periods (and optional block breakdown) required for a subject in a standard or overridden class section. |
| **Teacher Availability** | Explicit allowed, unavailable, or preferred time slots for a teacher. |
| **Teacher Workload** | Scheduled or configured instructional periods per day/week (distinguishing exact targets vs. hard caps vs. preferred targets). |
| **Classroom** | A general homeroom or specialized room (lab, computer room, hall) assignable to lessons. |
| **Resource** | Any exclusive physical or logical asset (room, shared equipment, lab) that cannot be double-booked. |
| **Hard Constraint** | A mandatory rule whose violation makes a timetable invalid and unpublishable. |
| **Soft Constraint** | A weighted optimization preference scored in the objective function without invalidating a timetable if unmet. |
| **Scheduling Rule** | A school-configurable parameter expressing a hard or soft constraint. |
| **Generation Job** | A persistent, asynchronously executed request to run the scheduling engine on one immutable snapshot. |
| **Generation Snapshot** | A frozen, immutable copy of all school inputs and rules captured at job creation time. |
| **Timetable Candidate** | A verified, non-published timetable produced by a generation job for principal comparison and review. |
| **Timetable Version** | An immutable historical or draft snapshot of a timetable's placed lessons and metadata. |
| **Published Timetable** | The single active, approved timetable version designated as official for a school's academic year/term. |
| **Locked Lesson** | A lesson pinned to a specific `(day, period)` slot that manual swaps or partial regeneration must preserve. |
| **Substitution** | Temporary replacement of an absent teacher's scheduled lesson on a specific date without altering the master timetable. |
| **Subscription** | Future commercial billing plan determining tenant entitlements, quotas, and active feature access. |

### Critical Domain Distinctions

1. **Standard vs. Division vs. Class Section:** `Standard V` is a grade definition; `G1` is a division label; **`V-G1`** is the actual class section receiving lessons and teacher assignments.
2. **Weekly Teaching Target vs. Maximum Teaching Capacity:** A **target** specifies the exact (or preferred) number of periods a teacher should teach; a **maximum capacity** is an upper bound that the solver must not exceed (the teacher may teach fewer periods).
3. **Subject Requirement vs. Teaching Assignment:** A **subject requirement** states what a class needs (e.g., `V-G1` needs 7 Math periods: 2 doubles + 3 singles); a **teaching assignment** states *who* delivers those periods (e.g., Teacher `T-014` teaches 7 Math periods to `V-G1`).
4. **Teacher Identity vs. User Account:** A **Teacher** is a scheduling domain record (referenced by historical timetables and assignments even without portal login). A **User Account** is an authentication identity; they may be linked optionally (always optional for teachers in V1.0, optional teacher link for principals).
5. **Principal Administrative Role vs. Teaching Responsibilities:** The principal's RBAC authority (`PRINCIPAL`) is independent of whether the principal teaches 0 periods or 10 periods per week; when teaching, the principal participates in the **same** unified teacher scheduling model.
6. **Timetable Candidate vs. Published Timetable:** A **candidate** is a solver output awaiting evaluation and may never be seen as official (and may become stale if configuration changes); the **published timetable** is the single atomically promoted official version.
7. **School Configuration vs. Immutable Historical Snapshots:** Live configuration is mutable for upcoming edits; **generation snapshots** and **published versions** are immutable records preserving what inputs produced historical timetables.

---

## 9. Assumptions

### Product Assumptions
- Initial release serves one school principal managing setup without delegated data-entry roles.
- Schools can supply accurate weekly subject requirements and teacher eligibility prior to generation.
- Essential timetable distribution in V1.0 happens via Excel/PDF/print rather than teacher/student logins.

### Technical Assumptions
- Development budget is ₹0 (no credit card, no paid cloud services, no paid solver licenses).
- Local development uses Windows 11 + Docker Desktop (WSL 2) + Java 21 LTS (pending activation verified in Phase 1).
- Shared-schema PostgreSQL multi-tenancy satisfies early commercial isolation needs when combined with strict application enforcement and optional PostgreSQL RLS evaluation.
- Google OR-Tools CP-SAT runs reliably in Java 21 on Windows (dev) and `glibc` Linux containers (CI/prod), to be confirmed via dedicated proof of concept.

---

## 10. Success Criteria

- **Correctness:** 100% of published timetables pass independent hard-constraint verification with zero teacher/class/room collisions and exact period counts.
- **Reliability:** Zero silent failures; timeouts, infeasibilities, and invalid inputs report distinct actionable states.
- **Isolation:** Zero cross-tenant read/write leaks verified by automated Testcontainers security tests.
- **Maintainability:** Clear modular boundaries, Flyway-managed schema, reproducible ADRs, and full requirement traceability.
- **Usability:** A principal can configure a medium school (~22 classes, ~44 teachers), trigger generation, inspect results, and export clean Excel/print timetables without editing spreadsheets manually.

---

## 11. Explicit Non-Goals (Initial Release)

- No microservices, Kafka, Redis, Kubernetes, or separate Python solver service in V1.0.
- No payment processing, subscription checkout, or Razorpay integration in V1.0.
- No student/parent portals, native mobile apps, attendance registers, or grading systems in V1.0.
- No AI-powered auto-configuration in V1.0.
- No automated substitution engine in V1.0 (preserved on roadmap for V1.2).
- No guarantee that every mathematically possible school dataset yields *multiple* distinct optimal solutions within a finite timeout.

---

## 12. Known Risks & Open Product Questions

| Risk | Impact | Mitigation Direction |
| --- | --- | --- |
| OR-Tools native loading / fat-JAR / `glibc` issues | High | Dedicated minimal Java 21 + Linux Docker PoC before full backend modeling. |
| Tight RAM on ₹0 free cloud hosts (`512 MB`) | High | Keep local Docker as primary dev/benchmark environment; evaluate paid compute before production SaaS. |
| OpenHTMLtoPDF maintenance lag / Java 21 warnings | Medium | Review community fork (`io.github.openhtmltopdf`) or alternative during PDF PoC. |
| Infeasible real-school rules entered by users | High | Build strong pre-generation checks and clear diagnostics before blaming the solver. |
| Ambiguous commercial license (MIT currently in repo) | Medium | Tracked for owner resolution prior to publishing proprietary commercial code. |

Key unresolved product decisions (exact weekly workload vs. capacity, odd double-lesson handling, break-crossing rules, retention limits, licensing, PDF library) are cataloged with stable IDs in [Requirements — Open Questions](01-requirements.md#8-open-questions).

---

## Related Documentation

- [Requirements Specification](01-requirements.md)
- [Capacity Estimation](02-capacity-estimation.md)
- [High-Level Design (HLD)](03-hld.md)
- [Domain Boundaries](architecture/domain-boundaries.md)
- [Scheduling Engine Architecture](architecture/scheduling-engine.md)
- [Multi-Tenancy Architecture](architecture/multi-tenancy.md)
