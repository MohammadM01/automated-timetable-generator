# iSM Timetables — Backend

Spring Boot foundation module for **iSM Timetables** (Modular Monolith, Java 21 LTS, PostgreSQL, Flyway, Spring Security).

> **Status:** Phase 15.2 verified (`132/132` tests passing; `identity` + complete `schoolconfig` V1.0 scheduling inputs + **two-stage Google OR-Tools CP-SAT engine**: Stage 1 feasibility-only covering all `18` active V1.0 hard constraints `CON-H01`, `H02`, `H04`–`H19`, followed by Stage 2 warm-started weighted soft optimization covering all `8` active V1.0 soft constraints `CON-S01`–`S07`, `CON-S09`, `IndependentPenaltyEvaluator`, `TimetableQualityReport`, and strict objective parity verification). **Canonical Fixture A** (`44T` incl. principal `load=2`, `22C`, `264A`, `1,096P`, `Mon–Thu=9, Fri=5, Sat=9, Sun=closed`, `ASSEMBLY`+`RECESS`) improved **`15,326 → 12,545` (`10 s`, `-18.15%`), `11,108` (`30 s`, `-27.52%`), `9,794` (`60 s`, `-36.10%`)** with `0` hard violations and exact parity. Multiple alternatives (Phase 15.3), production independent hard validator (Phase 15.4), persistent generation jobs, publication, `PUT /school/logo`, reporting, and frontend remain deferred (`SCHEDULING_ENGINE = NOT_IMPLEMENTED`, `readyForGeneration = false`).

## Prerequisites

- **Java 21 LTS** (Eclipse Temurin 21 or compatible JDK 21). `maven-enforcer-plugin` enforces Java `[21,22)` and Maven `>= 3.9`.
- **Docker Desktop** (Linux containers) for local PostgreSQL and Testcontainers integration tests.
- **No global Maven installation required** once the Maven Wrapper (`mvnw` / `mvnw.cmd`) is present.

## Activate Java 21 (Process-Local, Windows PowerShell)

If another JDK is active on global `PATH`, activate Java 21 only inside the current shell session:

```powershell
$Java21Home = Join-Path $env:LOCALAPPDATA 'Programs\Java\temurin-21'
if (-not (Test-Path (Join-Path $Java21Home 'bin\javac.exe'))) {
    throw "Temurin 21 JDK not found"
}
$env:JAVA_HOME = $Java21Home
$env:Path = "$Java21Home\bin;$env:Path"

java -version
javac -version
.\mvnw.cmd -v
```

On Linux / macOS / Git Bash, use `./mvnw` (or `sh mvnw` if the executable bit is not yet set in Git).

## Local Development Workflow

### 1. Start Local PostgreSQL

See [infrastructure/README.md](../infrastructure/README.md) to prepare your gitignored `infrastructure/.env` and start the dedicated Compose PostgreSQL container.

### 2. Run Automated Tests & Package

```powershell
cd backend
.\mvnw.cmd -B verify
```

Integration tests use **Testcontainers PostgreSQL** (`postgres:17.12-bookworm`) with disposable containers — they **never** connect to your persistent local development database and **never** use H2. Docker Desktop must be running.

### 3. Start the Packaged Application Locally

From the repository root (loads gitignored `infrastructure/.env` into the process only, activates local Java 21, and prints zero secrets):

```powershell
.\infrastructure\start-local-backend.ps1
```

### 4. Verify Health & Security Baseline

```powershell
Invoke-RestMethod http://127.0.0.1:8080/actuator/health
# Expected: @{status=UP}
```

- Unauthenticated requests to any non-health route return `401 Unauthorized` (`application/problem+json`) with an `X-Correlation-Id` header.
- Only `/actuator/health` (minimal `{"status":"UP"}`) is exposed; `/actuator/env`, `/actuator/beans`, `/actuator/heapdump`, etc. are disabled and inaccessible.

### 5. Stop the Application

Press `Ctrl+C` in the terminal running the backend process (graceful shutdown is enabled).

## Configuration Model

| File | Purpose | Tracked? |
| --- | --- | --- |
| `src/main/resources/application.yml` | Env-var-driven base config (zero secret defaults, `open-in-view=false`, `ddl-auto=validate`) | Yes |
| `src/main/resources/application-prod.yml` | Hardened production profile overrides (`secure` cookies, zero secret defaults) | Yes |
| `src/test/resources/application-test.yml` | Test profile defaults for Testcontainers integration tests | Yes |
| `application-local.yml` | Optional local developer overrides | **No** (gitignored) |

Required environment variables at startup: `DB_URL`, `DB_APP_USER`, `DB_APP_PASSWORD`, `DB_MIGRATOR_USER`, `DB_MIGRATOR_PASSWORD`, `ISM_ENVIRONMENT`. Optional: `DB_SCHEMA` (default `ism_app`), `SERVER_PORT` (default `8080`), `DB_POOL_MAX_SIZE`, `DB_POOL_MIN_IDLE`.

Future integration settings (email, billing, OR-Tools solver tuning) remain intentionally optional and are not required for startup.

## Flyway Migration Workflow

- Migrations live in `src/main/resources/db/migration/` using `V<number>__<snake_case>.sql`.
- Flyway connects using the dedicated **migration/schema owner role** (`DB_MIGRATOR_USER`), separate from the restricted runtime role (`DB_APP_USER`).
- `spring.flyway.clean-disabled=true` prevents accidental database wipes.
- Never edit or delete a migration once applied to a shared environment — always add a new forward migration (`V2__...`, `V3__...`).
- `V1__foundation_schema.sql` establishes the dedicated `ism_app` schema and least-privilege DML defaults.
- `V2__identity_and_tenancy.sql` creates `users`, `schools`, `school_settings`, `school_memberships`, and append-only `audit_events` with explicit privilege tightening (no runtime `DELETE` on identity tables; `SELECT, INSERT` only on `audit_events`).
- `V3__spring_session_jdbc.sql` creates `spring_session` and `spring_session_attributes` matching `spring-session-jdbc:4.2.0`.
- `V4__academic_calendar.sql` extends `schools` with optional cosmetic profile fields, aligns `school_settings` (`ALLOW_FREE_PERIODS`, `default_max_consecutive_periods`), and creates `academic_years`, `academic_terms`, `working_day_layouts`, and `time_slots` (with half-open `btree_gist` exclusion and `DEFERRABLE INITIALLY IMMEDIATE` constraints for swap-safe stable-UUID replacement).
- `V5__teacher_management.sql` creates `teachers`, `teacher_workload_policies`, and `teacher_slot_preferences` (XOR `time_slot_id` vs `working_day_layout_id`, `ON DELETE RESTRICT` composite FKs, partial unique principal index, normalized code uniqueness).
- `V6__academic_structure.sql` creates `standards` (`arw`), `class_sections` (`arw`, derived display label omitted from DB), and `class_slot_unavailabilities` (`arwd`, XOR `time_slot_id` vs `working_day_layout_id`, `ON DELETE RESTRICT` composite FKs).
- `V7__curriculum_and_teacher_eligibility.sql` adds `curriculum_revision` (`standards`, `class_sections`) & `eligibility_revision` (`teachers`), and creates `subjects` (`arw`), `subject_requirements` (`arwd`, inline `single_periods` + `double_blocks` with DB-level `ck_sr_block_sum_exact`), and `teacher_subject_eligibilities` (`arwd`, `UNIQUE NULLS NOT DISTINCT`).
- `V8__teaching_assignments.sql` creates `teaching_assignments` (`arwd`, single active teacher per `(school_id, academic_year_id, class_section_id, subject_id)` anchored to stable class-subject identity with derived weekly demand; no duplicate `allocated_weekly_periods` column).
- `V9__scheduling_rules_and_locked_lessons.sql` adds `subject_pref_revision` (`standards`, `class_sections`) & `uq_ta_consistency` (`teaching_assignments`), and creates `scheduling_rule_profiles` (`arw`, typed bounded `0..1000` weights for `CON-S01..S07`, `CON-S09`), `subject_slot_preferences` (`arwd`, `FR-028` sparse `PREFERRED`/`AVOIDED`/`PROHIBITED`), `locked_lessons` (`arwd`, `CON-H17`), and `locked_lesson_slots` (`arwd`, DB-enforced multi-slot class/teacher collision prevention).
- Remaining business schema tables start at `V10+`.

## Module Layout

Base package: `io.github.mohammadm01.ismtimetables`

- `config/` — `AppProperties`, `ClockConfig`, `CorrelationIdFilter`, `GlobalExceptionHandler` (RFC 9457 aligned with OpenAPI `errorCode` / `fieldErrors`), `SecurityConfig` (deny-by-default + SPA CSRF), `DatabaseStartupDiagnostics`.
- `identity/` — `api/` (`AuthController`, `CurrentSchoolController`, `AuthDtos`), `application/` (`RegistrationService`, `AuthenticationService`, `CurrentUserProvider`, `TenantContextResolver`, `SchoolAuthorizationService`, `SessionManagementService`, `AbsoluteSessionTimeoutFilter`, `EmailNormalizer`), `domain/`, `infrastructure/` (`AuthProperties`, `PasswordConfig` Argon2id, `SessionConfig` `JSESSIONID`, `SpaCsrfTokenRequestHandler`, `CsrfCookieFilter`, `AuthRateLimiter`), `persistence/`.
- `schoolconfig/` — school profile, settings, `scheduling_config_revision`, academic years/terms, dynamic calendar (`CalendarValidator` + swap-safe deferred-constraint replacement), readiness checklist, and narrow `SchoolOnboardingPort`.
- `shared/security/` — immutable `AuthorizedSchool` & `TenantPrincipalPort` cross-module authorization seam (zero dependency from `schoolconfig` onto `identity`).
- `audit/` — append-only `AuditService` (`MANDATORY` + `REQUIRES_NEW` independent denial logging) + `AuditEventEntity`.
- `shared/error/` — typed `ApiException`.
- `generation/` — `application/SchedulingInputAdapter` (anti-corruption adapter converting `schoolconfig.domain.SchedulingInputSnapshot` → `scheduler.domain.SchedulingProblem`; persistent jobs deferred to Phase 15.1+).
- `scheduler/` — **zero Spring/JPA/HTTP/schoolconfig imports** (`ArchitectureRulesTest` enforced):
  - `domain/` — pure immutable contracts (`SchedulingProblem`, `IndexedSchedulingProblem`, `LessonDemand`, `LessonDemandNormalizer`, `CandidatePlacement`, `CandidateDomain`, `SparseCandidateGenerator`, `CandidateDomainValidator`, `SchedulingOptions`, `ExecutionDeadline`, `CancellationToken`/`Source`, `SolverStatusMapper`, `SchedulingStatus`).
  - `application/` — `SchedulingEngine`, `SolverRuntimeAvailability`, `SchedulingPreparationService`.
  - `infrastructure/ortools/` — isolated native JNI runtime (`OrToolsRuntimeInitializer`, `CpSatCancellationWatcher`, `OrToolsSmokeRunner`).
- `timetable/`, `reporting/` — boundary markers (`package-info.java`) only.
- Architectural rules are enforced in `ArchitectureRulesTest` (ArchUnit).

## Troubleshooting

- **Wrong Java version error from Maven Enforcer:** Activate Java 21 in the same shell session before invoking `.\mvnw.cmd`.
- **Testcontainers cannot connect to Docker:** Start Docker Desktop and verify `docker ps` succeeds under the `desktop-linux` context.
- **Missing environment variable at startup:** Verify `infrastructure/.env` exists and launch via `infrastructure\start-local-backend.ps1` (or export the required variables into your shell).
- **Port `8080` in use:** Set `SERVER_PORT` in `infrastructure/.env` to an available port (e.g., `8081`).
- **Maven dependency download slow/blocked:** Re-run `.\mvnw.cmd -B verify` once connectivity to `repo.maven.apache.org` is restored.
