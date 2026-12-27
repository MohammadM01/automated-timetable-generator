# iSM Timetables — Isolated OR-Tools CP-SAT Proof of Concept

**Status:** `EXPERIMENT / POC` (Not the production application — zero Spring MVC, DB, JPA, or Auth inside the plain Java module)  
**Package:** `io.github.mohammadm01.ismtimetables.solverpoc`

---

## 1. Objective
Validate whether **Java 21 LTS + Google OR-Tools CP-SAT `9.15.6755`** loads natively, enforces real school scheduling hard/soft constraints, passes an independent zero-OR-Tools validator, supports cooperative cancellation (`CpSolver.stopSearch()`), runs inside an Ubuntu/`glibc` Linux Docker container, and loads inside a **Spring Boot `4.2.1`** executable fat JAR.

---

## 2. Technology Versions
- **Java:** Eclipse Temurin `21.0.13.1` LTS (enforced via `maven-enforcer-plugin:3.5.0`)
- **Solver:** `com.google.ortools:ortools-java:9.15.6755` *(transitively bundles `win32-x86-64`, `linux-x86-64`, `linux-aarch64`, `darwin-x86-64`, `darwin-aarch64`, `jna:5.14.0`, `protobuf-java:4.33.1`)*
- **Tests:** JUnit Jupiter `5.11.4`, Maven Surefire `3.5.2`
- **Packaging:** Maven Compiler `3.13.0` (release `21`), Maven Shade `3.6.0`
- **Linux Base Image:** `eclipse-temurin:21-jre` (Ubuntu/`glibc` — **never** Alpine/`musl`!)
- **Separate Boot Spike (`boot-spike/`):** Spring Boot `4.2.1` (command-line only; zero web/DB)

---

## 3. Directory Structure
- `pom.xml` — self-contained plain Java Maven build
- `Dockerfile`, `.dockerignore` — isolated Linux `glibc` build (`~151 kB` context)
- `src/main/java/.../model/DomainModels.java` — immutable Java 21 records + `CancellationToken` / `CancellationSource`
- `src/main/java/.../validation/` — `PreGenerationValidator`, `IndependentScheduleValidator` (zero OR-Tools imports!)
- `src/main/java/.../solver/` — `CpSatSmokeTest`, `CpSatSchedulingEngine` (sparse block-start BoolVars + optional warm-start hints), `TwoStageSchedulingService` (Stage 1 feasibility → Stage 2 optimization w/ shared deadline & safe 9-scenario selection)
- `src/main/java/.../fixture/SyntheticFixtures.java` — `TINY`, `SMALL`, `MEDIUM`, `REFERENCE` (`616A` baseline), `REFERENCE_REALISTIC` (`264A`, `66` doubles), `REFERENCE_REALISTIC_AVAIL` (Day 6 off, part-time, principal admin blocks, `minFree=1`), `SINGLE_SOLUTION`, `INFEASIBLE`
- `src/main/java/.../application/SolverPocApp.java` — CLI (`smoke|tiny|small|medium|reference|reference-realistic|twostage-small|twostage-medium|twostage-ref|twostage-ref-avail|alt-small|alt-medium|alt-ref|twostage-suite|alternatives|infeasible|cancel|cancel-pre|benchmark|all`)
- `src/test/java/.../` — `SolverPocTest` (`32` tests) + `TwoStageSchedulingTest` (`14` tests) = **`46` automated JUnit 5 tests**
- `boot-spike/` — separate non-web Spring Boot `4.2.1` executable JAR loading spike
- `results/benchmark-summary.md` — measured Windows & Linux benchmark evidence

---

## 4. Running on Windows (PowerShell 5.1 — Process-Local Java 21)
```powershell
$Java21Home = Join-Path $env:LOCALAPPDATA 'Programs\Java\temurin-21'
$env:JAVA_HOME = $Java21Home
$env:Path = "$Java21Home\bin;$env:Path"
Set-Location experiments\solver-poc
mvn -B clean package
java -Xmx1g -jar target\solver-poc-0.1.0-POC.jar tiny
java -Xmx1g -jar target\solver-poc-0.1.0-POC.jar reference-realistic 2
```

## 5. Running Linux `glibc` Docker Verification
```powershell
Set-Location experiments\solver-poc
docker build -t ism-timetables-solver-poc:0.1.0-poc .
docker run --rm --memory=2g --cpus=2 --network=none ism-timetables-solver-poc:0.1.0-poc all
docker run --rm --memory=2g --cpus=2 --network=none ism-timetables-solver-poc:0.1.0-poc reference-realistic 2
```

---

## 6. Implemented Constraints vs. Exclusions
- **Implemented (`HC-POC-01`–`13`):** teacher/class collisions, exact weekly allocations, daily/weekly caps, principal limits, unavailability, mandatory consecutive blocks, day/break boundaries, min-free teaching periods (excludes breaks), max consecutive teaching (break-reset toggle), locked lessons.
- **Soft objectives (4):** daily workload spread (`max - min`), subject same-day repeats (`max(0, sum - 1)`), teacher internal idle gaps (exact two-sided linearization), non-preferred teacher slots.
- **Out of scope (deferred to production):** rooms/labs (`CON-H03`/`H20`), co-teaching, combined/split classes, alternating weeks, minimal-change regen (`CON-S08`), triple blocks, DB/API integration.
- **Note:** Generated `target/` artifacts stay gitignored and must never be committed.
