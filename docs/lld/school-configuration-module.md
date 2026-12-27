# School Configuration Module LLD — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design — Illustrative Java Signatures Only)  
**Module:** `schoolconfig` | **Owned Tables:** `schools`, `school_settings`, `school_assets`, `academic_years`, `academic_terms`, `working_day_layouts`, `time_slots`, `standards`, `class_sections`, `class_unavailability`, `subjects`, `subject_requirements`, `lesson_block_specs`, `subject_slot_preferences`, `teachers`, `teacher_workload_policies`, `teacher_subject_eligibilities`, `teacher_slot_preferences`, `teaching_assignments`, `scheduling_rule_profiles`, `locked_lessons`

---

## 1. Key Responsibilities & Enforced Domain Rules
1. Principal's exact weekly target must never exceed `maxWeeklyPeriods` (`OQ-001`).
2. Principal may configure `teachingEnabled = false` (`0` periods) without creating fake assignments (`BR-003`).
3. Breaks (`slot_type != 'TEACHING'`) increment `break_group_no` and **never** auto-count as guaranteed free teaching periods (`BR-008`, `OQ-003`).
4. Division overrides store **complete** effective rows (`CLASS_OVERRIDE`); updating Standard defaults never overwrites existing overrides; removing an override restores inheritance (`BR-023`).
5. Lesson block decomposition validates `Σ(duration × count) == weeklyPeriods` strictly (`BR-005` — never auto-rounds odd counts!).
6. Assignment updates lock **`class_sections` `FOR UPDATE`** (plus sorted **`teachers` `FOR UPDATE`**) preventing write skew (`4 + 2 + 2 = 8 > 6`).
7. Teacher/subject/class deactivation is soft (`is_active = false`), preserving historical references (`BR-014`).
8. Academic year rollover (V1.1) deep-copies active structure without mutating prior years.
9. Every **scheduling-relevant** mutation calls `SchoolConfigRevisionService.bump(schoolId)` inside the same transaction; cosmetic profile updates (`address`, `contactEmail`, `logo`) do **not** (`BR-018`).

---

## 2. Core Services & Representative Signatures

```java
public interface SchoolConfigRevisionService {
    // Acquires brief lock on schools row in global lock order; increments scheduling_config_revision
    SchedulingConfigRevision bump(SchoolId schoolId);
    SchedulingConfigRevision current(SchoolId schoolId);
}

public interface EffectiveRequirementResolver {
    // Resolves STANDARD default vs complete CLASS_OVERRIDE + missing/disabled status
    List<EffectiveClassSubjectRequirement> resolveForYear(SchoolId schoolId, AcademicYearId yearId);
    Optional<EffectiveClassSubjectRequirement> resolve(
        SchoolId schoolId, AcademicYearId yearId, ClassSectionId classId, SubjectId subjectId);
    CoverageReconciliation reconcile(SchoolId schoolId, AcademicYearId yearId);
}

public class TeachingAssignmentService {
    // Global lock order: schools (rev) -> academic_years -> class_sections (UUID asc) -> teachers (UUID asc)
    public TeachingAssignment assignOrUpdate(TenantContext ctx, UpsertAssignmentCommand cmd);
    public void deactivate(TenantContext ctx, AcademicYearId yearId, UUID assignmentId);
}

public class SubjectRequirementService {
    // Validates BR-005 block sum inside TX; STANDARD edits touch non-overridden divisions only
    public SubjectRequirement upsertStandardDefault(TenantContext ctx, UpsertRequirementCommand cmd);
    public SubjectRequirement createOrUpdateOverride(TenantContext ctx, ClassSectionId classId, UpsertRequirementCommand cmd);
    public void removeOverrideAndRestoreInheritance(TenantContext ctx, ClassSectionId classId, SubjectId subjectId);
}

public class TeacherService {
    public Teacher registerTeacher(TenantContext ctx, CreateTeacherCommand cmd);
    public TeacherWorkloadPolicy upsertWorkloadPolicy(TenantContext ctx, UpsertWorkloadCommand cmd);
    public void deactivateTeacher(TenantContext ctx, TeacherId teacherId); // locks teacher FOR UPDATE
}
```

### How `EffectiveRequirementResolver` Handles Every Case
1. **Standard default only:** Returns `STANDARD` row (`inherited = true`).
2. **Division override present:** Returns complete `CLASS_OVERRIDE` row (`inherited = false`), even if `weeklyPeriods == 0` (explicit opt-out, `EC-007`).
3. **Missing requirement:** Reported explicitly in `CoverageReconciliation.missingRequirements()` (never silently defaulted to `0`).
4. **Disabled requirement (`is_active = false`):** Excluded from demand; if active `teaching_assignments` still point to it, flagged as orphaned assignment diagnostic!
5. **Teacher assignment coverage:** Sums active `teaching_assignments.allocated_weekly_periods` per `(classSection, subject)` comparing against effective `weeklyPeriods` (`unassigned > 0` or `overAssigned > 0`).

---

## 3. Concurrency, Lock Ordering & Testing Strategy
- **Global Lock Order:** `schools` → `academic_years` → `standards` → `class_sections` *(UUID asc)* → `teachers` *(UUID asc)*.
- **Why lock `class_sections`:** Even when a class inherits from `STANDARD` with no override row, locking the concrete `class_sections` row prevents two concurrent assignments from racing past `SUM <= required` without blocking sibling divisions!
- **Testing:** Unit tests for `EffectiveRequirementResolver`, `LessonBlockSpecification` sums (`7 = 2×2+3×1`, `3×2+1×1`, `1×2+5×1`, reject `2×2+2×1`), `WorkloadLimit` (`5×6 = 30 < 33`!), and Testcontainers concurrency test `DB-IT-018`.

---

## Related Documentation
- [Teaching Assignment Sequence](../diagrams/lld-teaching-assignment-sequence.md)
- [Transactions & Concurrency](../database/transactions-and-concurrency.md)
