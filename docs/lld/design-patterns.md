# Design Patterns, SOLID & Anti-Patterns — iSM Timetables

**Document Status:** `PROPOSED` (Phase 4 Design — Pragmatic Selection Only)

---

## 1. Selected Patterns (And Why Each Earns Its Place)

| Pattern | Actual Problem | Proposed Classes | Why It Helps | Simpler Alternative & Trade-Off | Drop When... |
| --- | --- | --- | --- | --- | --- |
| **Adapter** | Decouple business scheduling from native Google OR-Tools JNI APIs | `SchedulingEngine` ← `CpSatSchedulingEngine` | Lets `generation` unit-test with fake engines & swap solvers later | Direct `CpModel` calls in `GenerationWorker` (tight coupling!) | Never |
| **Strategy** | Multiple export formats (`.xlsx`, future PDF) | `ReportExporter` ← `ExcelReportExporter`, `PdfReportExporter` | Open for new formats without editing controller/assembler | `if/else` switch (fine for 2, messy as formats grow) | If only 1 format ever ships |
| **Factory** | Build complex immutable `GenerationSnapshot` & expand `LessonBlock` occurrences cleanly | `GenerationSnapshotFactory`, `LessonOccurrenceFactory` | Centralizes normalization, SHA-256 hashing & PII exclusion | Scattered constructor calls (error-prone!) | Never |
| **Builder** | Assemble readable immutable test fixtures & CP-SAT models | `CpSatModelBuilder`, `ObjectiveBuilder`, test fixture builders | Eliminates 12-parameter telescoping constructors | Huge constructors (unreadable) | Small 2–4 field records |
| **Repository / Port** | Isolate aggregate data access & cross-module seams | `TeachingAssignmentRepository`, `TimetablePersistencePort`, `AuditEventPort` | Enables clean fakes, tenant scoping & zero circular deps | Direct entity access across modules | Never |
| **State (via enum + sealed types)** | Enforce legal `BR-022` job transitions & `VersionKind` rules | `GenerationJob` + `GenerationJobStatus`, `SolveOutcome` sealed interface | Compile-time exhaustiveness & rejects illegal transitions | Unchecked string setters (bug magnet!) | Never |
| **Policy Object** | Encapsulate complex resource/publication rules | `PublicationPolicy`, `GenerationResourcePolicy`, `CandidateDiversityPolicy` | Pure, millisecond-testable rule logic | Buried inside giant `@Service` methods | Trivial 1-line checks |
| **Command** | Express state-changing actions clearly w/ Bean Validation | `UpsertAssignmentCommand`, `PublishTimetableCommand`, `SwapCommand` | Explicit inputs, clean DTO boundaries | Passing raw entities or 10 method params | — |
| **DI (Constructor Injection)** | Wire collaborators cleanly for testing & immutability | Spring constructor injection (`final` fields) | Zero hidden static globals; trivial Mockito/fake tests | Field `@Autowired` (hides bloat) | Never |

### Explicitly **Rejected / Deferred** Patterns
- **Specification Pattern (full generic AST):** Over-engineering for V1.0 — explicit JPQL/query methods are clearer and safer.
- **Unrestricted Generic Rules Engine / Plugin DSL:** Impossible to reason about invariants or optimize in CP-SAT.
- **Abstract Factory / Inheritance Hierarchies for Constraints:** A flat group of focused validators/builders beats deep fragile inheritance trees!
- **Singleton Static Helpers (non-pure):** Use Spring beans + immutable value objects (pure stateless functions like `FormulaInjectionSanitizer` are fine).

---

## 2. SOLID Principles Applied to iSM Timetables
- **S — Single Responsibility:** `PreGenerationValidator` ≠ `CpSatSchedulingEngine` ≠ `DefaultScheduleValidator` ≠ `PublicationService`.
- **O — Open/Closed:** Add `PdfReportExporter` or a new soft constraint weight without rewriting controllers or `GenerationWorker`.
- **L — Liskov Substitution:** `FakeSchedulingEngine` (tests) and `CpSatSchedulingEngine` (prod) obey identical `SchedulingEngine` immutability, cancellation & outcome contracts.
- **I — Interface Segregation:** Small focused ports (`AuditEventPort`, `TimetablePersistencePort`, `SchoolConfigRevisionService`) instead of one 40-method `TimetableFacade`.
- **D — Dependency Inversion:** `generation` depends on `SchedulingEngine` / `ScheduleValidator` abstractions — zero imports from `com.google.ortools.*`.

---

## 3. Anti-Patterns Actively Avoided
- God services (`SchoolService` doing auth, config, solving, and exports)
- Fat controllers (business logic or `@Transactional` inside REST controllers)
- Anemic models (public setters bypassing `BR-005` / `BR-022` / `content_revision`)
- Abstraction without purpose (single-use trivial `IFooService` + `FooServiceImpl` pairs for simple internal helpers)
- Circular module dependencies & giant `utils/` / `common/` dumping grounds
