package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentPenaltyEvaluator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.IndependentScheduleValidator;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ScheduleValidationResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SoftConstraintId;
import io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools.CpSatSchedulingEngine;
import io.github.mohammadm01.ismtimetables.schoolconfig.domain.SchedulingRulesPolicy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/**
 * Pure-Java OR-Tools benchmark on the exact 44T/22Div/23Subj/272Assign/1,096P/69D/958S
 * Phase F16.6 bell-schedule fixture (Mon–Thu &amp; Sat 12:00–17:30 with Lunch 15:00–15:15,
 * Fri 10:00–13:00 no break, Sun closed) across 3 deterministic seeds.
 */
class PhaseF166SolverBenchmarkTest {

    @Test
    void benchmarkMultiSeedQualityAndIdleGaps() {
        SchedulingProblem problem = buildExactBellProblem();
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        long[] seeds = {42L, 101L, 777L};
        double totalGaps = 0;
        int feasibleCount = 0;

        for (long seed : seeds) {
            SchedulingOptions opts = new SchedulingOptions(
                    seed, 2, Duration.ofSeconds(45), 0.30,
                    ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 1
            );
            long memBefore = usedMb();
            long t0 = System.nanoTime();
            SchedulingResult res = engine.solve(problem, opts, CancellationToken.none());
            long ms = (System.nanoTime() - t0) / 1_000_000L;
            long memDelta = Math.max(0L, usedMb() - memBefore);

            assertThat(res.status().name()).isIn("FEASIBLE", "OPTIMAL_PROVEN", "TIMED_OUT_WITH_INCUMBENT");
            ScheduleValidationResult val = IndependentScheduleValidator.validate(problem, res.lessons());
            assertThat(val.valid()).isTrue();
            var eval = val.penaltyEvaluation();
            long gaps = eval.rawPenaltyOf(SoftConstraintId.CON_S02);
            long bal = eval.rawPenaltyOf(SoftConstraintId.CON_S01);
            long dist = eval.rawPenaltyOf(SoftConstraintId.CON_S03);
            long adj = eval.rawPenaltyOf(SoftConstraintId.CON_S09);
            int maxTeacherGap = eval.internalGapsByTeacher().values().stream().mapToInt(Integer::intValue).max().orElse(0);
            double avgTeacherGap = eval.internalGapsByTeacher().values().stream().mapToInt(Integer::intValue).average().orElse(0.0);
            long s1Penalty = res.qualityReport() != null ? res.qualityReport().initialWeightedPenalty() : eval.totalWeightedPenalty();

            System.out.printf(
                    "F166_BENCH seed=%d status=%s hardViol=%d s1Pen=%d finalPen=%d gaps=%d avgGap=%.2f maxGap=%d bal=%d sameDay=%d adj=%d ms=%d memDeltaMb=%d%n",
                    seed, res.status(), val.hardViolationCount(), s1Penalty, eval.totalWeightedPenalty(),
                    gaps, avgTeacherGap, maxTeacherGap, bal, dist, adj, ms, memDelta
            );
            totalGaps += gaps;
            feasibleCount++;
        }
        System.out.printf("F166_BENCH_AVG feasible=%d/%d avgTotalGaps=%.1f%n",
                feasibleCount, seeds.length, totalGaps / seeds.length);
    }

    private static long usedMb() {
        Runtime rt = Runtime.getRuntime();
        return (rt.totalMemory() - rt.freeMemory()) / (1024 * 1024);
    }

    static SchedulingProblem buildExactBellProblem() {
        // Exact 50 teaching slots across Mon-Thu & Sat (9/day, lunch breakGroup 0->1 after P5) + Fri (5/day, no break)
        List<Integer> days = List.of(1, 2, 3, 4, 5, 6);
        List<TimeSlotSpec> slots = new ArrayList<>();
        String[] regStarts = {"12:00", "12:36", "13:12", "13:48", "14:24", "15:15", "15:50", "16:25", "17:00"};
        String[] regEnds   = {"12:36", "13:12", "13:48", "14:24", "15:00", "15:50", "16:25", "17:00", "17:30"};
        String[] friStarts = {"10:00", "10:36", "11:12", "11:48", "12:24"};
        String[] friEnds   = {"10:36", "11:12", "11:48", "12:24", "13:00"};
        for (int dow : days) {
            UUID dayId = UUID.nameUUIDFromBytes(("day-" + dow).getBytes());
            boolean isFri = (dow == 5);
            int periods = isFri ? 5 : 9;
            for (int p = 1; p <= periods; p++) {
                UUID slotId = UUID.nameUUIDFromBytes(("slot-" + dow + "-" + p).getBytes());
                int seq = (!isFri && p > 5) ? p + 1 : p;
                int breakGroup = (!isFri && p > 5) ? 1 : 0;
                boolean adjNext = (p < periods) && !(!isFri && p == 5);
                String st = isFri ? friStarts[p - 1] : regStarts[p - 1];
                String en = isFri ? friEnds[p - 1] : regEnds[p - 1];
                slots.add(new TimeSlotSpec(slotId, dayId, dow, seq, p, breakGroup, st, en, adjNext));
            }
        }

        String[] stds = {"V", "VI", "VII", "VIII", "IX", "X"};
        int[] divCounts = {3, 4, 4, 4, 4, 3};
        List<ClassSectionSpec> classes = new ArrayList<>();
        Map<String, UUID> clsByKey = new HashMap<>();
        Map<String, UUID> stdByCode = new HashMap<>();
        for (int i = 0; i < stds.length; i++) {
            UUID stdId = UUID.nameUUIDFromBytes(("std-" + stds[i]).getBytes());
            stdByCode.put(stds[i], stdId);
            for (int d = 1; d <= divCounts[i]; d++) {
                UUID cid = UUID.nameUUIDFromBytes(("cls-" + stds[i] + "-G" + d).getBytes());
                classes.add(new ClassSectionSpec(cid, stdId, stds[i] + " G" + d, Set.of()));
                clsByKey.put(stds[i] + ":G" + d, cid);
            }
        }

        String[] subjCodes = {
                "URDU", "MARATHI", "HINDI", "ARABIC", "ENGLISH", "MATHS", "ALGEBRA", "GEOMETRY",
                "EVS", "SCIENCE", "SCI9", "SCI10A", "SCI10B", "SS", "HISTORY", "GEOGRAPHY",
                "PE", "WE", "DRAWING", "COMPUTER", "MI", "WS", "DFS"
        };
        Map<String, UUID> subjByCode = new HashMap<>();
        for (String sc : subjCodes) {
            subjByCode.put(sc, UUID.nameUUIDFromBytes(("subj-" + sc).getBytes()));
        }

        List<TeacherSpec> teachers = new ArrayList<>();
        UUID[] tIds = new UUID[44];
        tIds[0] = UUID.nameUUIDFromBytes("teacher-PRINCIPAL".getBytes());
        teachers.add(new TeacherSpec(tIds[0], true, 2, 7, null, null, null, null, 2, Set.of(), Set.of(), Set.of()));
        for (int t = 1; t < 44; t++) {
            tIds[t] = UUID.nameUUIDFromBytes(("teacher-T" + t).getBytes());
            teachers.add(new TeacherSpec(tIds[t], false, 6, 33, null, null, null, null, 4, Set.of(), Set.of(), Set.of()));
        }

        record Req(String code, int w, int s, int d) {}
        Map<String, List<Req>> currByStd = Map.of(
                "V", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("HINDI", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("EVS", 13, 13, 0),
                        new Req("PE", 2, 2, 0), new Req("WE", 2, 0, 1), new Req("DRAWING", 2, 0, 1),
                        new Req("COMPUTER", 2, 0, 1), new Req("MI", 4, 4, 0)
                ),
                "VI", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("HINDI", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("SCIENCE", 7, 7, 0),
                        new Req("SS", 6, 6, 0), new Req("COMPUTER", 2, 0, 1), new Req("PE", 2, 2, 0),
                        new Req("DRAWING", 2, 0, 1), new Req("WE", 2, 0, 1), new Req("MI", 4, 4, 0)
                ),
                "VII", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("HINDI", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("SCIENCE", 7, 7, 0),
                        new Req("SS", 6, 6, 0), new Req("COMPUTER", 2, 0, 1), new Req("PE", 2, 2, 0),
                        new Req("DRAWING", 2, 0, 1), new Req("WE", 2, 0, 1), new Req("MI", 4, 4, 0)
                ),
                "VIII", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("ARABIC", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("MATHS", 7, 7, 0), new Req("SCIENCE", 7, 7, 0),
                        new Req("SS", 6, 6, 0), new Req("COMPUTER", 1, 1, 0), new Req("PE", 2, 2, 0),
                        new Req("DRAWING", 2, 0, 1), new Req("WE", 2, 0, 1), new Req("MI", 4, 4, 0)
                ),
                "IX", List.of(
                        new Req("URDU", 6, 6, 0), new Req("MARATHI", 3, 3, 0), new Req("ARABIC", 3, 3, 0),
                        new Req("ENGLISH", 6, 6, 0), new Req("ALGEBRA", 4, 4, 0), new Req("GEOMETRY", 4, 4, 0),
                        new Req("SCI9", 7, 1, 3), new Req("HISTORY", 3, 3, 0), new Req("GEOGRAPHY", 3, 3, 0),
                        new Req("PE", 2, 2, 0), new Req("COMPUTER", 2, 0, 1), new Req("WS", 2, 2, 0),
                        new Req("DFS", 2, 2, 0), new Req("MI", 3, 3, 0)
                ),
                "X", List.of(
                        new Req("URDU", 7, 7, 0), new Req("MARATHI", 4, 4, 0), new Req("ARABIC", 3, 3, 0),
                        new Req("ENGLISH", 7, 7, 0), new Req("ALGEBRA", 4, 4, 0), new Req("GEOMETRY", 4, 4, 0),
                        new Req("SCI10A", 4, 0, 2), new Req("SCI10B", 4, 0, 2), new Req("HISTORY", 4, 4, 0),
                        new Req("GEOGRAPHY", 3, 3, 0), new Req("PE", 2, 2, 0), new Req("WS", 2, 2, 0),
                        new Req("DFS", 2, 2, 0)
                )
        );

        int[] rem = new int[44];
        rem[0] = 7;
        for (int k = 1; k < 44; k++) rem[k] = 33;
        Map<String, Integer> pref = new HashMap<>();
        int pool = 1;
        List<AssignmentSpec> assigns = new ArrayList<>();
        for (int i = 0; i < stds.length; i++) {
            String std = stds[i];
            for (Req req : currByStd.get(std)) {
                String ssKey = std + ":" + req.code();
                for (int d = 1; d <= divCounts[i]; d++) {
                    int chosen = -1;
                    if ("IX".equals(std) && d == 1 && "HISTORY".equals(req.code())) {
                        chosen = 0;
                    } else {
                        Integer p = pref.get(ssKey);
                        if (p != null && rem[p] >= req.w()) chosen = p;
                        else {
                            for (int tr = 0; tr < 43; tr++) {
                                int cand = 1 + ((pool + tr) % 43);
                                if (rem[cand] >= req.w()) {
                                    chosen = cand;
                                    pref.put(ssKey, cand);
                                    pool = cand + 1;
                                    break;
                                }
                            }
                        }
                    }
                    rem[chosen] -= req.w();
                    UUID aid = UUID.nameUUIDFromBytes(("asg-" + std + "-G" + d + "-" + req.code()).getBytes());
                    assigns.add(new AssignmentSpec(
                            aid, clsByKey.get(std + ":G" + d), stdByCode.get(std), subjByCode.get(req.code()), tIds[chosen],
                            req.s(), req.d(), 0, 0, req.s(), req.d(), req.w() > 12 ? 3 : 2, 1
                    ));
                }
            }
        }

        var dw = SchedulingRulesPolicy.DEFAULT_WEIGHTS;
        SoftRuleWeights weights = new SoftRuleWeights(
                dw.balancedDailyLoad(), dw.minimizeTeacherGaps(), dw.subjectDistribution(),
                dw.preferredMorningSubjects(), dw.avoidLateSubjects(), dw.preferredTeacherPeriods(),
                dw.balancedFreeSpread(), dw.avoidAdjacentSingles()
        );
        return new SchedulingProblem(
                UUID.nameUUIDFromBytes("school-f166".getBytes()),
                UUID.nameUUIDFromBytes("year-f166".getBytes()),
                1L, 1L, true, weights, days, slots, teachers, classes, assigns, List.of(), List.of()
        );
    }
}
