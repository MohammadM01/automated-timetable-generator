# LLD Diagram: Concurrent Teaching Assignment Sequence (Write-Skew Prevention)

**Document Status:** `PROPOSED` (Phase 4 — Closes `4 + 2 + 2 = 8 > 6` Race!)

## 1. Purpose
Shows how locking the concrete **`class_sections`** row `FOR UPDATE` (plus sorted **`teachers`** rows) prevents two simultaneous requests from exceeding a class's required English periods — even when the class inherits from a Standard default with **no** override row.

## 2. Mermaid Diagram

```mermaid
sequenceDiagram
    participant A as Request A (+2 English V-G1)
    participant B as Request B (+2 English V-G1)
    participant Svc as TeachingAssignmentService
    participant DB as PostgreSQL

    Note over DB: V-G1 English effective req = 6, currently assigned = 4
    par Concurrent submissions
        A->>Svc: assignOrUpdate(+2)
        B->>Svc: assignOrUpdate(+2)
    end

    rect rgb(235, 245, 255)
        Note over Svc,DB: Global Lock Order: schools -> academic_years -> class_sections -> teachers
        A->>DB: SELECT class_sections(V-G1) FOR UPDATE [ACQUIRED]
        B->>DB: SELECT class_sections(V-G1) FOR UPDATE [WAITS]
        A->>DB: SELECT SUM(allocated_weekly_periods) -> 4
        A->>DB: 4 + 2 = 6 <= 6 (OK) -> INSERT/UPDATE assignment + bump revision
        A->>DB: COMMIT [releases lock]
    end

    rect rgb(255, 240, 240)
        DB-->>B: Lock acquired on class_sections(V-G1)
        B->>DB: SELECT SUM(allocated_weekly_periods) -> 6 (sees A's commit!)
        B->>DB: 6 + 2 = 8 > 6 -> REJECT (422 ASSIGNMENT_OVER_CAPACITY)
        B->>DB: ROLLBACK
    end
```

## 3. Walkthrough
1. Both Request A and Request B pass authZ (`TenantContext`) and enter `TeachingAssignmentService`.
2. Both attempt `SELECT ... FROM class_sections WHERE school_id=? AND id=? FOR UPDATE`.
3. Request A wins the lock, sums `4`, saves `+2` (total `6`), bumps `schedulingConfigRevision`, and commits.
4. Request B acquires the lock **after** A commits, re-reads fresh sum `6`, sees `6 + 2 = 8 > 6`, and rolls back cleanly with `422`.

## 4. Design Decisions
- Locking `class_sections` (not `schools` or `standards`) keeps contention strictly scoped to `V-G1` — edits to `V-G2` run completely in parallel!
- Works identically whether `V-G1` inherits from Standard V or holds a `CLASS_OVERRIDE` row.

## 5. Failure Scenarios
- Multi-class/multi-teacher batch edits sort UUIDs ascending before locking to prevent AB/BA deadlocks.

## 6. Interview Explanation
*"A plain `READ COMMITTED` sum check suffers from write skew: both requests read `4` and write `2`, giving `8 > 6`. Locking the concrete `class_sections` row `FOR UPDATE` serializes just that class without blocking the rest of the school."*
