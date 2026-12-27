# Capacity Estimation — iSM Timetables

**Document Status:** `PROPOSED` (Refined in Phase 2.1 — Analytical estimates only; NO benchmarks executed)

> Source-based aggregate figures are marked **Known Reference**. Working-week structures, assignment counts, row sizes, and runtimes are explicitly marked **Assumed**. No solver benchmarks or production measurements have been run yet.

---

## 1. Reference School Demand Breakdown (`Known Reference`)

Anonymized planning inputs (no real school names or spreadsheets stored in this repository):

| Standard | Weekly Periods / Division | Divisions | Subtotal Weekly Periods |
| --- | ---: | ---: | ---: |
| `V` | `50` | `3` | `150` |
| `VI` | `50` | `4` | `200` |
| `VII` | `50` | `4` | `200` |
| `VIII` | `49` | `4` | `196` |
| `IX` | `50` | `4` | `200` |
| `X` | `50` | `3` | `150` |
| **Total** | — | **`22`** | **`1,096`** |

**Arithmetic Check:** `(50 × 3) + (50 × 4) + (50 × 4) + (49 × 4) + (50 × 4) + (50 × 3) = 150 + 200 + 200 + 196 + 200 + 150 = 1,096` weekly teaching periods.

Additional known reference counts:
- **Teachers:** `44`
- **Standards:** `6`
- **Class sections:** `22`
- **Standard-subject configuration entries:** `74`
- **Listed teacher weekly periods:** `1,426` (`OQ-001`: semantics unconfirmed — capacity vs. exact target)
- **Aggregate difference:** `1,426 - 1,096 = 330`

---

## 2. Class-Level Weekly Slot Scenario Comparison (`22` Class Sections)

Do **not** assume every school uses the same working week. Comparing four candidate weekly class-slot grids against the known `1,096` required weekly periods:

| Scenario | Slots / Class | Total Class Slots (`22 × S`) | Required Periods | Aggregate Diff (`Avail - Req`) | Utilization (`Req / Avail`) | Per-Standard Surplus / Shortage (`V` / `VI` / `VII` / `VIII` / `IX` / `X`) | Class-Level Capacity Sufficient? | Global Feasibility Proven? |
| --- | ---: | ---: | ---: | ---: | ---: | --- | --- | --- |
| **Scenario A** *(Assumed)* | `42` | `924` | `1,096` | **`-172` (shortage)** | `118.61%` | `-24` / `-32` / `-32` / `-28` / `-32` / `-24` | **No** (short `7–8`/div) | **No — Proven Impossible** |
| **Scenario B** *(Assumed)* | `47` | `1,034` | `1,096` | **`-62` (shortage)** | `106.00%` | `-9` / `-12` / `-12` / `-8` / `-12` / `-9` | **No** (short `2–3`/div) | **No — Proven Impossible** |
| **Scenario C** *(Assumed)* | `50` | `1,100` | `1,096` | **`+4` (surplus)** | `99.64%` | `0` / `0` / `0` / **`+4` (`+1`/div)** / `0` / `0` | **Yes** *(tight)* | **No** *(requires full solve)* |
| **Scenario D** *(Assumed)* | `54` | `1,188` | `1,096` | **`+92` (surplus)** | `92.26%` | `+12` / `+16` / `+16` / `+20` / `+16` / `+12` | **Yes** *(buffer)* | **No** *(requires full solve)* |

### Explicit Note on Scenario C (`50` Weekly Slots)
- `22 × 50 = 1,100` total class slots leaves **exactly `4` unallocated slots** — **1 unused slot in each of the 4 Standard VIII divisions (`VIII-G1`–`VIII-G4`)**, while Standards `V`, `VI`, `VII`, `IX`, and `X` sit at **100% occupancy** (`0` buffer).
- Per `OQ-002`, those 4 slots must follow explicit school policy (e.g., approved free/study period or end-of-day only) — **never** by inventing fake teaching assignments.
- Even in Scenario D (`+92` buffer slots), **class-level capacity sufficiency does NOT prove scheduling feasibility**, because teacher availability, breaks, double lessons, and subject qualifications must all satisfy simultaneously.

---

## 3. Separate Teacher Capacity Analysis

**Known Illustrative Teacher Distribution** (`44` teachers totaling `1,426` listed weekly periods):

| Group | Count | Listed Weekly Periods Each | Daily Max Each | Weekly Subtotal | Daily Max Subtotal |
| --- | ---: | ---: | ---: | ---: | ---: |
| Group 1 | `43` | `33` | `6` | `1,419` | `258` |
| Group 2 *(e.g., Principal / Part-time)* | `1` | `7` | `2` | `7` | `2` |
| **Total** | **`44`** | — | — | **`1,426`** | **`260`** |

**Arithmetic Check:** `(43 × 33) + (1 × 7) = 1,419 + 7 = 1,426`; daily cap sum `(43 × 6) + (1 × 2) = 258 + 2 = 260`.

### Interaction of Weekly Capacity, Daily Limits, and Working Days

| Working Week Assumption | Group 1 Daily-Cap Ceiling (`days × 6`) | Group 1 Effective Cap (`min(33, days×6)`) | Group 2 Daily-Cap Ceiling (`days × 2`) | Group 2 Effective Cap (`min(7, days×2)`) | **Combined Daily-Cap Ceiling** | **Combined Effective Upper Bound** *(if listed = max cap)* |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| **5 working days** *(Assumed)* | `30`/wk | **`30`/wk** *(deficit `-3`/teacher; `-129` total)* | `10`/wk | **`7`/wk** *(capped by listed `7`)* | **`1,300`/wk** (`43×30 + 1×10`) | **`1,297`/wk** (`43×30 + 7`) |
| **6 working days** *(Assumed)* | `36`/wk | **`33`/wk** *(capped by listed `33`)* | `12`/wk | **`7`/wk** *(capped by listed `7`)* | **`1,560`/wk** (`43×36 + 1×12`) | **`1,426`/wk** (`43×33 + 7`) |

**Key Takeaways:**
1. **Daily-cap ceiling vs. combined effective upper bound:**
   - **5-day week:** `43×(5×6) + (5×2) = 1,300` (theoretical daily-limit ceiling), whereas `43×min(33, 30) + min(7, 10) = 43×30 + 7 =` **`1,297`** (effective upper bound when listed weekly figures represent maximum capacities).
   - **6-day week:** `43×(6×6) + (6×2) = 1,560` (theoretical daily-limit ceiling), whereas `43×min(33, 36) + min(7, 12) = 43×33 + 7 =` **`1,426`** (effective upper bound when listed weekly figures represent maximum capacities).
2. **Working-day coupling (`EC-013`):** A teacher capped at `6` periods/day in a **5-day week** can teach at most `30` periods — **not `33`**. Treating `33` as an exact target on a 5-day calendar is immediately mathematically infeasible during pre-validation.
3. **Actual usable capacity can be lower:** Availability/time-off slots, guaranteed free teaching periods (breaks excluded per `OQ-003`), consecutive caps, and subject qualifications shrink usable capacity below `1,297` / `1,426`.
4. **Why aggregate headroom never proves feasibility:** Surplus in one subject/time-window cannot cover shortages in another subject or peak double-block period.
5. **Unresolved import semantics (`OQ-001`):** Imported `weekly_periods` retains unresolved semantics (maximum capacity vs. exact target vs. preferred target). Always separate `maxWeeklyPeriods`, `maxDailyPeriods`, optional `exactWeeklyTarget`, optional `preferredWeeklyTarget`, and `minFreePeriods`.

---

## 4. Solver Modeling Quantities & Variable Estimates

Do **not** conflate these distinct modeling layers:

| Layer | Definition | Reference Value (Medium School) | Source Basis |
| --- | --- | ---: | --- |
| **Subject definitions** | Distinct catalog subjects in a school (e.g., Math, Physics, English) | `~18` *(est.)* | **Assumed** |
| **Standard-subject entries** | Standard-level curriculum configuration rows | **`74`** | **Known Reference** |
| **Effective class-subject requirements** | Resolved weekly demand + block specs for each `(classSection, subject)` (after applying inheritance & division overrides) | `~264` *(est. ~12/class × 22; could be ~`270` if ~`74/6 ≈ 12.3`)* | **Assumed** (exact division overrides unknown) |
| **Teaching assignments** | `(teacher, subject, classSection, allocatedPeriods)` mappings delivering effective requirements (1:1 if no split assignments) | `~264` *(higher if split teachers share one class-subject)* | **Assumed** |
| **Individual lesson occurrences** | Atomic scheduled period units (or fewer blocks: e.g., `2 dbl + 3 sgl = 5` block occurrences covering `7` periods) | **`1,096` period occurrences** *(~`800–1,000` blocks depending on doubles)* | `1,096` **Known Reference**; block count **Assumed** |
| **Primary decision variables** | Sparse boolean variables placing each valid `(assignment/block, validStartSlot)` | **`~10,560`** *(at `~264` assignments × `~40` valid open slots)* | **Assumed** |
| **Auxiliary variables** | Daily teacher loads, idle-gap indicators, distinct-day indicators, soft-penalty integers, block-start links | `~5,000–25,000` *(depends on active soft rules)* | **Assumed** |

### Dense vs. Sparse Modeling Comparison *(Using Assumed `S = 54`, `A ≈ 264`, `Subj ≈ 18`)*

| Profile | Naive 4D Dense `(T×C×Subj×S)` | Assignment-Slot Dense `(A×S)` | Sparse Valid-Domain `(A×S_valid)` |
| --- | ---: | ---: | ---: |
| **Small** (`C=10, T=20, S=40, A≈120, Subj≈12, S_valid≈32`) *(Assumed)* | `96,000` | `4,800` | `~3,840` |
| **Medium / Ref** (`C=22, T=44, S=54, A≈264, Subj≈18, S_valid≈40`) | `940,896` | `14,256` | `~10,560` *(+ aux → est. `15k–35k`)* |
| **Large** (`C=60, T=120, S=54, A≈720, Subj≈24, S_valid≈40`) *(Assumed)* | `9,331,200` | `38,880` | `~28,800` |

**Why Runtime Cannot Be Predicted from Input Size Alone:** Tight constraints, break-bounded doubles, interchangeable symmetries, soft-constraint optimality gaps, CPU core count, and off-heap RAM affect CP-SAT runtime far more than raw variable count. **No guaranteed solve time is claimed.**

---

## 5. Storage Growth, Concurrency & Resource Estimates

Formulas assume rough PostgreSQL row size `~200 B` (data + PK/indexes, **unmeasured estimate**) and decimal MB (`1 MB = 1,000,000 B`):

| Asset | Formula | 1 Medium School / Year | 100 Medium Schools / Year |
| --- | --- | ---: | ---: |
| Active published timetable | `1,096 × 200 B` | `~0.22 MB` | `~21.9 MB` |
| Historical versions (`20`/school/yr, assumed) | `20 × 1,096 × 200 B` | `~4.38 MB` | `~438.4 MB` |
| Immutable JSON snapshots (`50`/school/yr, `175 KB` raw mid / `~35 KB` gzip, assumed) | `50 × 175 KB` | `~8.75 MB` raw (`~1.75 MB` gzip) | `~875 MB` raw (`~175 MB` gzip) |
| Jobs & audit events (`2,000`/school/yr × `500 B`, assumed) | `2,000 × 500 B` | `~1.0 MB` | `~100 MB` |
| Config rows (`< 3,000 × 250 B`, assumed) | — | `< 1 MB` | `< 100 MB` |
| **Total DB estimate (+30% WAL/index buffer)** | Sum × `1.3` | **`~10–20 MB / yr`** *(gzip snapshots)* | **`~1.1–2.0 GB / yr`** *(gzip)* |

- **Primary Scaling Bottleneck:** **CPU cores and off-heap C++ RAM** during concurrent CP-SAT solves — NOT database disk size.
- **Two Separate Concurrency Controls (`OQ-010`):**
  1. **Application-level worker concurrency:** max simultaneous jobs claimed (dev baseline: `1` per school, `1` active per dev instance).
  2. **Solver internal parallelism (`num_search_workers`):** CPU threads spawned *inside* one CP-SAT solve.
  Multiplying both recklessly saturates CPU and native memory (e.g., `4` jobs × `8` solver threads = `32` contending threads on a laptop/small container!).
- **Estimated Exports (unmeasured):** Master `.xlsx` workbook `~100–400 KB`; PDF pack `~300 KB–2 MB`.

---

## 6. Future Benchmark Plan & Phase 7 Isolated PoC Cross-Reference

> **Update (Phase 7 & 7.1 Isolated PoC):** Preliminary local measurements for `BM-01`–`BM-04` and initial `glibc` Docker `2 GiB` runs are recorded in [experiments/solver-poc/results/benchmark-summary.md](../experiments/solver-poc/results/benchmark-summary.md). In Phase 7.1, **two-stage solving** (Stage 1 feasibility → Stage 2 warm-started optimization w/ `CpModel.addHint`) delivered verified valid schedules across `Small` (`75.14%` penalty cut), `Medium` (`75.92%` cut — previously timed out without a candidate in single-shot `20s`), `Reference-Realistic` (`34.73%` Win / `36.71%` Linux cut), and `Reference-Realistic-Avail` (`33.09%` Win / `35.63%` Linux cut). Total process working set reached `~388–394 MiB` on Windows `w=2` optimization (includes JVM heap, non-heap, stacks, native allocations, and OS libs — NOT native solver memory alone). `BM-05` (`60C/120T`) and `BM-06` (`512 MB`/`1 GB` caps) remain pending.

| Benchmark | Dataset | Metrics to Record | Decision Gate |
| --- | --- | --- | --- |
| `BM-01` | Tiny synthetic (`2T, 2C, 3×3`) | Load time, correctness, validator pass | Confirms JNI loading |
| `BM-02` | Small (`10C, 20T, 5×8`) | Time to feasible, peak RSS | Baseline overhead |
| `BM-03` | Medium synthetic (`22C, 44T`, Scenario C `50` slots & Scenario D `54` slots, `1,096` periods, `43×33`+`1×7`) | Time to feasible, score curve, diversity, peak RSS, `num_search_workers` sweep (`1, 2, 4, 8`) | Sets realistic default budgets (`OQ-011`) |
| `BM-04` | Tight / Infeasible (`5`-day `33/wk` cap `6/day`, broken double block) | Pre-val catch vs `INFEASIBLE` vs timeout | Confirms `BR-009` & diagnostics |
| `BM-05` | Large synthetic (`60C, 120T, 54` slots) | Peak RSS, budget behavior, DB save time | Defines future worker sizing |
| `BM-06` | `glibc` Linux Docker (`512 MB` / `1 GB` / `2 GB` caps) | OOM resilience, startup, native extraction | Validates demo vs prod hosting |

---

## Related Documentation

- [Project Overview](00-project-overview.md)
- [Requirements Specification](01-requirements.md)
- [High-Level Design (HLD)](03-hld.md)
- [Scheduling Engine Architecture](architecture/scheduling-engine.md)
