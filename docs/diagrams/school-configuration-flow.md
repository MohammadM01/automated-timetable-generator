# Diagram: School Configuration Flow

**Document Status:** `PROPOSED`

## 1. Purpose
Shows the sequential onboarding and configuration flow a School Principal completes so inputs are structurally complete and reconciled before timetable generation runs.

## 2. Mermaid Diagram

```mermaid
flowchart TD
    Start["Dashboard (Authenticated Principal)"] --> Profile["1. School Profile & Timezone"]
    Profile --> Cal["2. Academic Year, Working Days, Variable Periods & Breaks"]
    Cal --> Prin["3. Principal Teaching Rules (0 periods OR linked Teacher caps & free time)"]
    Prin --> Struct["4. Standards & Divisions (e.g., Standard V -> V-G1, V-G2, V-G3)"]
    Struct --> Subj["5. Subjects & Lesson Block Specs (e.g., 7 = 2 double + 3 single)"]
    Subj --> BlockCheck{"Block Sum == Total?"}
    BlockCheck -->|"No (BR-005)"| FixSubj["Reject with exact deficit/surplus"]
    FixSubj --> Subj
    BlockCheck -->|"Yes"| Teach["6. Teachers, Eligibility, Workload Caps & Availability"]
    Teach --> Assign["7. Teaching Assignments (Teacher x Subject x Class x Periods)"]
    Assign --> Reconcile{"All Class-Subjects Assigned & Caps Valid?"}
    Reconcile -->|"No (BR-006)"| FixAssign["Highlight Unassigned / Overloaded Rows"]
    FixAssign --> Assign
    Reconcile -->|"Yes"| Rules["8. Soft Preferences & Optional Locked Lessons"]
    Rules --> Ready["Ready for Pre-Generation Validation & Solve"]
```

## 3. Step-by-Step Walkthrough
1. Principal sets school profile and timezone.
2. Configures working days, per-day period counts, bell times, breaks, and assembly slots.
3. Configures personal teaching status early (zero periods or full unified Teacher limits).
4. Creates dynamic standards and divisions inheriting standard-level defaults (with optional overrides).
5. Enters subjects and explicit lesson block counts (`Σ count × duration == total`).
6. Adds teachers (unique internal IDs), workload caps, and availability matrices.
7. Maps teachers to class-subject allocations and resolves any coverage deficits or teacher overloads.
8. Sets soft weights and optional locked lessons before unlocking generation.

## 4. Component Responsibilities
- **React Hook Form + Zod:** Immediate client-side feedback on forms and block sums.
- **School Config Domain Services:** Authoritative server-side invariant checks and `config_version` bumping.
- **PostgreSQL:** Stores normalized config rows with tenant-scoped constraints and optimistic `@Version`.

## 5. Key Design Decisions
- Principal configured early in onboarding (`FR-012`) using the unified Teacher model (`BR-003`).
- Lesson block math validated on save so odd remaining periods are never silently dropped (`BR-005`).

## 6. Failure Scenarios
- Overlapping break times or zero schedulable slots → rejected at Calendar step.
- Editing config after a candidate was generated → bumps `config_version`, marking prior candidate stale without altering its immutable snapshot.

## 7. Short Interview Explanation
*"Onboarding enforces domain invariants as you build the school model — block durations must sum to exact weekly totals, principals share the unified teacher model, and assignments must reconcile against requirements and caps before the solver is ever invoked."*
