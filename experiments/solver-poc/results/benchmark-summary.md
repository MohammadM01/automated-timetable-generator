# Phase 7 Benchmark Summary — iSM Timetables OR-Tools CP-SAT PoC

**Status:** `LOCALLY VERIFIED (Isolated Experiment — NOT Production SLAs)`  
**Solver:** `com.google.ortools:ortools-java:9.15.6755` | **Java:** Eclipse Temurin `21.0.13.1` LTS  
**Hardware:** Intel Core i5-12500H (`12C/16T`), `15.71 GB` RAM (`Docker`: `2` CPUs, `2 GiB` cap, `eclipse-temurin:21-jre` Ubuntu/`glibc`)

---

## 1. Windows vs. Linux Container Results (Actual Measured Values)

| Run / Fixture | Environment | Workers | Vars / Aux / Cons | Status | Solve Time | Val Time | Total Time | Heap Used | Peak RSS (`WS`) | Obj / Ind Penalty |
| --- | --- | ---: | --- | --- | ---: | ---: | ---: | ---: | ---: | --- |
| `SMOKE` (`x+y=10`) | Windows 11 | 1 | `2 / 0 / 1` | `OPTIMAL` | `40.54 ms` | — | — | — | — | `x=8, y=2` (`init=3,744.54 ms`) |
| `SMOKE` (`x+y=10`) | Linux Docker | 1 | `2 / 0 / 1` | `OPTIMAL` | `18.25 ms` | — | — | — | — | `x=8, y=2` (`init=419.20 ms`) |
| `Tiny` (`2T/2C/3×3`, Opt) | Windows 11 | 1 | `37 / 82 / 127` | `OPTIMAL` | `36.94 ms` | `4.53 ms` | `101.48 ms` | `17.0 MiB` | — | `27 == 27` |
| `Tiny` (`2T/2C/3×3`, Opt) | Linux Docker | 1 | `37 / 82 / 127` | `OPTIMAL` | `20.66 ms` | `5.21 ms` | `69.54 ms` | `11.7 MiB` | — | `27 == 27` |
| `Small-Feas` (median of 3) | Windows 11 | 1 | `809 / 240 / 680` | `OPTIMAL` | **`114.99 ms`** (`109.58–122.90`) | `0.44–2.80 ms` | `125–157 ms` | `6.3–21.5 MiB` | `161.2 MiB` *(proc)* | `0 == 0` |
| `Small-Opt` (post-fix `sec=10`) | Windows 11 | 1 | `809 / 1,304 / 2,064` | `TIMED_OUT_WITH_INCUMBENT` | `~10 s` cap | — | — | — | — | **`225 == 225` (`diff=0`)** |
| `Small-Opt` (post-fix `sec=10`) | Linux Docker | 1 | `809 / 1,304 / 2,064` | `TIMED_OUT_WITH_INCUMBENT` | `9,601.67 ms` | `4.64 ms` | `10,177.80 ms` | `17.2 MiB` | — | **`187 == 187` (`diff=0`)** |
| `Medium-Feas` (2 completed runs pre-pipe-deadlock) | Windows 11 | 1 | `13,650 / 780 / 2,440` | `OPTIMAL` | `2,302.87 / 2,263.09 ms` | `4.15–4.37 ms` | `2,376–2,441 ms` | `25.3–54.3 MiB` | `161.2 MiB` *(proc)* | `0 == 0` |
| `Medium-Opt` (`20s` cap) | Windows 11 | 1 | `13,650 / 3,520 / 5,180` | `TIMED_OUT_NO_SOLUTION` | `20,068.65 ms` | `0.00 ms` | `20,173.94 ms` | `22.2 MiB` | — | N/A |
| `Medium-Opt` (`20s` cap) | Linux Docker | 1 | `13,650 / 3,520 / 5,180` | `TIMED_OUT_NO_SOLUTION` | `20,030.19 ms` | `0.00 ms` | `20,112.39 ms` | `24.6 MiB` | — | N/A |
| `Reference` baseline (`616A`, `0` dbl, Feas) | Windows 11 | 1 | `30,800 / 2,200 / 6,390` | `TIMED_OUT_NO_SOLUTION` | `60,069.14 ms` | `0.00 ms` | `60,294.23 ms` | `61.6 MiB` | — | N/A |
| `Reference` baseline (`616A`, `0` dbl, Feas) | Linux Docker | 1 | `30,800 / 2,200 / 6,390` | `OPTIMAL` | **`53,951.84 ms`** | `3.46 ms` | `54,170.49 ms` | `40.1 MiB` | — | `0 == 0` |
| **`Reference-Realistic` (`264A`, `66` dbl, Feas)** | **Windows 11** | **2** | **`15,378 / 2,200 / 6,154`** | **`OPTIMAL`** | **`1,129.26 ms`** | **`10.63 ms`** | **`4,763.34 ms`** | **`26.7 MiB`** | **`188.2 MiB`** | **`0 == 0`** |
| **`Reference-Realistic` (`264A`, `66` dbl, Feas)** | **Windows 11** | **4** | **`15,378 / 2,200 / 6,154`** | **`OPTIMAL`** | **`1,164.02 ms`** | **`10.77 ms`** | **`4,771.35 ms`** | **`26.2 MiB`** | **`223.0 MiB`** | **`0 == 0`** |
| **`Reference-Realistic` (`264A`, `66` dbl, Feas)** | **Linux Docker** | **2** | **`15,378 / 2,200 / 6,154`** | **`OPTIMAL`** | **`717.60 ms`** | **`5.17 ms`** | **`1,351.68 ms`** | **`24.9 MiB`** | — | **`0 == 0`** |

> **Important Memory Distinction:** `Heap Used` is JVM heap only (`Runtime.totalMemory - freeMemory`). **`Peak RSS (WS)`** on Windows captures total process memory including native C++ OR-Tools off-heap allocations (`188.2 MiB` at `w=2`, `223.0 MiB` at `w=4` — roughly **7–8×** larger than JVM heap!).

---

## 2. Cancellation Verification (`CpSolver.stopSearch()`)
| Run | Environment | Before Fix | After Fix (Daemon Watcher → `solver.stopSearch()`) |
| --- | --- | --- | --- |
| `cancel-pre` (before 1st solution) | Linux Docker | Waited full budget (`+20,564.9 ms`!) | Requested `+1,001.9 ms` → stopped **`+1,062.0 ms`** (**`60.1 ms`** latency!) |
| `cancel-pre` (before 1st solution) | Windows 11 | *(not tested pre-fix)* | Requested `+1,011.4 ms` → stopped **`+3,163.6 ms`** *(incl. cold JVM native load)* |
| `cancel` (baseline ref) | Windows 11 | `+3,535.2 ms` (on 1st callback) | Requested `+1,013.6 ms` → stopped **`+3,503.4 ms`** |

---

## 3. Packaging Spike Summary (Plain Shaded JAR vs. Spring Boot `4.2.1` Executable JAR)
| Artifact | Platform | ClassLoader | Native Init | Smoke Result | Exit | Size |
| --- | --- | --- | ---: | --- | :---: | ---: |
| `solver-poc-0.1.0-POC.jar` (shaded) | Windows 11 | `AppClassLoader` | `3,744.54 ms` | `OPTIMAL (x=8, y=2)` | `0` | `114.22 MiB` |
| `solver-poc-0.1.0-POC.jar` (shaded) | Linux Docker | `AppClassLoader` | `419.20 ms` | `OPTIMAL (x=8, y=2)` | `0` | `695 MB` img |
| `ortools-boot-spike-0.1.0-POC.jar` (Boot `4.2.1`) | Windows 11 | `LaunchedClassLoader` | `3,524.62 ms` | `OPTIMAL (x=8, y=2)` | `0` | `122.84 MiB` |
| `ortools-boot-spike-0.1.0-POC.jar` (Boot `4.2.1`) | Linux Docker | `LaunchedClassLoader` | `379.14 ms` | `OPTIMAL (x=8, y=2)` | `0` | `712 MB` img |

*(Note: Spring Boot `4.2.1` managed `protobuf-java:4.36.2` over OR-Tools' `4.33.1` with zero runtime failure on the smoke test; full production model parity should still be verified at integration time.)*

---

## 4. `task-563` Delay Root Cause & Recovery
- **Root Cause:** The initial PowerShell wrapper script for `task-563` set `RedirectStandardOutput = $true` and waited on `while (-not $proc.HasExited)` before calling `ReadToEnd()`, triggering a classic **4,096-byte Windows anonymous pipe buffer deadlock** (`PID 10692` stalled at byte `4,096` with only `40.69 s` CPU and `30.7 MiB` WS after `38.5 min`!).
- **Recovery:** Terminated **only** verified experiment `PID 10692`, preserved all completed output, and switched all subsequent benchmark wrappers to **file-redirected output (`Start-Process -RedirectStandardOutput`) with explicit per-run watchdogs**.

---

## 5. Honest Limitations
- `Reference-Realistic` tested **feasibility-only** (`66` mandatory doubles, `0` conflicts, zero hints); adding teacher unavailability windows, min-free periods, and full soft optimization on 22 classes will increase solve time and requires dedicated Phase 8+ tuning (e.g., two-phase feasibility-then-optimize or LNS/hints!).
- Linux container peak RSS (`docker stats`) was not sampled for the `0.72 s` short run (completed before polling).
- All numbers are **local synthetic PoC evidence**, NOT production SaaS SLAs.


---

## 6. Phase 7.1 — Two-Stage Scheduling Optimization Results (Actual Measured Values)

*(Phase 7 baseline sections above are preserved unchanged. Note on fixture comparison: `616A` baseline and `264A` realistic fixtures have **different structures** and are NOT compared as a pure algorithmic speedup. Note on memory: **Total Process Working Set (`peakWS`)** includes JVM heap + JVM non-heap/metaspace + thread stacks + native C++ OR-Tools allocations + OS/runtime libraries — it is **NOT** exclusively native solver memory.)*

### A. Two-Stage Optimization (`w=2`, `40%` Stage 1 share, `addHint` + exact upper bound, zero hard violations!)
| Fixture | Environment | Budget | Stage 1 Status (`ms`, `pen`) | Stage 2 Status (`ms`, `pen`) | Final Pen (`Source`) | Improvement `%` | Total `ms` | Peak Process `WS` |
| --- | --- | ---: | --- | --- | --- | ---: | ---: | ---: |
| `Small` (`8T/4C/5×6`) | Windows 11 | `15 s` | `OPTIMAL` (`3,694.4`, `354`) | `TIMED_OUT_WITH_INCUMBENT` (`11,358.6`, `88`) | **`88`** (`STAGE_2`) | **`75.14%`** | `15,055.1` | `128.3 MiB` |
| `Medium` (`20T/10C/39S`) | Windows 11 | `25 s` | `OPTIMAL` (`4,691.3`, `1,362`) | `TIMED_OUT_WITH_INCUMBENT` (`20,491.3`, `328`) | **`328`** (`STAGE_2`) | **`75.92%`** | `25,184.4` | `284.2 MiB` |
| `Ref-Realistic` (`44T/22C/264A/66DBL`) | Windows 11 | `40 s` | `OPTIMAL` (`4,930.3`, `4,239`) | `TIMED_OUT_WITH_INCUMBENT` (`35,312.0`, `2,767`) | **`2,767`** (`STAGE_2`) | **`34.73%`** | `40,246.1` | `394.2 MiB` |
| `Ref-Realistic` (`44T/22C/264A/66DBL`) | **Linux Docker** | `40 s` | `OPTIMAL` (`1,349.7`, `4,239`) | `TIMED_OUT_WITH_INCUMBENT` (`38,903.4`, `2,683`) | **`2,683`** (`STAGE_2`) | **`36.71%`** | `40,255.9` | *(not sampled)* |
| `Ref-Realistic-Avail` *(Day6 off, PT, Prin AM block, `minFree=1`)* | Windows 11 | `40 s` | `OPTIMAL` (`4,808.4`, `4,188`) | `TIMED_OUT_WITH_INCUMBENT` (`35,417.1`, `2,802`) | **`2,802`** (`STAGE_2`) | **`33.09%`** | `40,229.0` | `388.1 MiB` |
| `Ref-Realistic-Avail` *(Day6 off, PT, Prin AM block, `minFree=1`)* | **Linux Docker** | `40 s` | `OPTIMAL` (`1,296.4`, `4,188`) | `TIMED_OUT_WITH_INCUMBENT` (`38,983.9`, `2,696`) | **`2,696`** (`STAGE_2`) | **`35.63%`** | `40,282.3` | *(not sampled)* |

*(Formula: `(stage1Penalty - finalPenalty) / stage1Penalty × 100`, strictly under identical rule weights `(3, 5, 4, 1)`.)*

### B. Alternative Candidate Diversity (`3` Requested, `w=2`, Feasibility-Only, Canonical Placements, `0` Hard Violations)
| Fixture | Env | Found | Total `ms` | Pairwise Symmetric Diffs | Peak Process `WS` |
| --- | --- | :---: | ---: | --- | ---: |
| `Small` (`96P`) | Windows 11 | `3 / 3` | `4,009.6 ms` | `C1–C2: 162`, `C1–C3: 164`, `C2–C3: 160` | `109.0 MiB` |
| `Medium` (`360P`) | Windows 11 | `3 / 3` | `5,924.2 ms` | `C1–C2: 708`, `C1–C3: 698`, `C2–C3: 694` | `205.2 MiB` |
| `Ref-Realistic` (`1,096P`) | Windows 11 | `3 / 3` | `7,164.4 ms` | `C1–C2: 1,986`, `C1–C3: 1,986`, `C2–C3: 1,992` | `232.3 MiB` |

*(Docker image: `ism-timetables-solver-poc:0.1.1-poc`, `sha256:792a9a05...`. Cumulative Windows benchmark time: `139.54 s`.)*
