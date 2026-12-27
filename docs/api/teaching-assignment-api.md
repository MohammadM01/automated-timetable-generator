# Teaching Assignments, Rule Profiles & Locked Lessons API — iSM Timetables

**Document Status:** `PROPOSED` (Phase 5 Design) | **Base Path:** `/api/v1` | **OpenAPI:** [openapi.yaml](openapi.yaml)

---

## 1. Endpoint Summary (`8` Operations)

All endpoints require authenticated active `PRINCIPAL` membership; mutations require `X-XSRF-TOKEN`.

| Method | Path | `operationId` | Concurrency / Locking | Key Rules | FR / BR / AC |
| --- | --- | --- | --- | --- | --- |
| `GET` | `/academic-years/{yearId}/teaching-assignments` | `listTeachingAssignments` | Read-only | Paginated, filter by `classSectionId`, `teacherId`, `subjectId` | `FR-036`, `FR-037` |
| `POST` | `/academic-years/{yearId}/teaching-assignments` | `createTeachingAssignment` | `class_sections FOR UPDATE` + sorted `teachers FOR UPDATE` | Reconciles vs effective req (`BR-006`) + teacher cap (`BR-007`) + eligibility (`CON-H18`) | `FR-036`, `FR-037`, `DB-IT-018` |
| `PATCH` | `/academic-years/{yearId}/teaching-assignments/{assignmentId}` | `updateTeachingAssignment` | Same lock order + `If-Match` | Rejects cross-school/year IDs (`404`) | `FR-036`, `AC-005` |
| `DELETE` | `/academic-years/{yearId}/teaching-assignments/{assignmentId}` | `deleteTeachingAssignment` | `class_sections FOR UPDATE` | `409 DEPENDENT_RESOURCE_CONFLICT` if referenced by historical lessons (`RESTRICT`) | `FR-036`, `BR-014` |
| `GET` | `/academic-years/{yearId}/teaching-assignments/coverage` | `getAssignmentCoverage` | Read-only | Lists unassigned/over-assigned class-subjects + overloaded teachers | `FR-038`, `AC-009` |
| `GET` | `/academic-years/{yearId}/rule-profiles` | `listRuleProfiles` | Read-only | Lists school soft-constraint weight profiles | `FR-046`, `OQ-012` |
| `PUT` | `/academic-years/{yearId}/rule-profiles/{profileId}` | `updateRuleProfile` | `If-Match` + bumps `profileVersion` & config rev | Integer weights (`CON-S01`–`S09`, `>= 0`) | `FR-046`, `OQ-012` |
| `PUT` | `/academic-years/{yearId}/locked-lessons` | `replaceLockedLessons` | Global lock order + bumps config rev | Rejects break/day-crossing or colliding teacher/class locks (`CON-H17`, `AC-012`) | `FR-056`, `AC-012` |

---

## 2. Write-Skew Prevention Recap (`4 + 2 + 2 = 8 > 6`)
Concurrent `POST /teaching-assignments` calls adding `+2` each to a class requiring `6` (currently `4` assigned) are serialized inside PostgreSQL by locking the target **`class_sections` row `FOR UPDATE`** (in ascending UUID order, whether inheriting or overriding!) before summing `allocated_weekly_periods`. One commits (`201 Created`); the second reads `SUM = 6`, rejects **`422 ASSIGNMENT_CAPACITY_EXCEEDED`**, and leaves the database strictly valid.

- **Synthetic Multi-Assignment Example (`Teacher T1`):** `V-G1 English (6)`, `V-G2 English (6)`, `IX-G1 History (5)` — total `17/wk` reconciled against `T1`'s workload policy.
- **Planned Tests:** `API-IT-020`–`022`, `DB-IT-018`.
