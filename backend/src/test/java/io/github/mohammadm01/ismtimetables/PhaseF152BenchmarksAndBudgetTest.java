package io.github.mohammadm01.ismtimetables;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.mohammadm01.ismtimetables.scheduler.domain.CancellationToken;
import io.github.mohammadm01.ismtimetables.scheduler.domain.ExecutionMode;
import io.github.mohammadm01.ismtimetables.scheduler.domain.MultiAlternativeResult;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingOptions;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.AssignmentSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.ClassSectionSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomRequirementSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSoftWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.RoomSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.SoftRuleWeights;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TeacherSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingProblem.TimeSlotSpec;
import io.github.mohammadm01.ismtimetables.scheduler.domain.SchedulingStatus;
import io.github.mohammadm01.ismtimetables.scheduler.infrastructure.ortools.CpSatSchedulingEngine;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

/**
 * Phase F15.2 realistic 5-scenario solver benchmark & single global deadline verification.
 * Samples peak JVM heap every 20 ms during execution.
 */
class PhaseF152BenchmarksAndBudgetTest {

    private static final SoftRuleWeights DEFAULT_SOFT = new SoftRuleWeights(10, 15, 10, 5, 5, 8, 5, 10);
    private static final RoomSoftWeights DEFAULT_ROOM_SOFT = new RoomSoftWeights(25, 15, 20, 30, 20);

    @Test
    void realisticFiveScenarioBenchmarksAndGlobalDeadlineCheck() throws Exception {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();

        Object[][] scenarios = {
                {"A_10T_5C", 10, 5, false, 1, ExecutionMode.FEASIBILITY_ONLY, 15},
                {"A_10T_5C", 10, 5, false, 3, ExecutionMode.FEASIBILITY_ONLY, 15},
                {"A_10T_5C", 10, 5, false, 5, ExecutionMode.FEASIBILITY_ONLY, 20},
                {"A_10T_5C_OPT", 10, 5, false, 1, ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 8},
                {"B_25T_12C", 25, 12, false, 1, ExecutionMode.FEASIBILITY_ONLY, 20},
                {"B_25T_12C", 25, 12, false, 3, ExecutionMode.FEASIBILITY_ONLY, 20},
                {"B_25T_12C", 25, 12, false, 5, ExecutionMode.FEASIBILITY_ONLY, 25},
                {"B_25T_12C_OPT", 25, 12, false, 1, ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 8},
                {"C_44T_22C", 44, 22, false, 1, ExecutionMode.FEASIBILITY_ONLY, 20},
                {"C_44T_22C", 44, 22, false, 3, ExecutionMode.FEASIBILITY_ONLY, 25},
                {"C_44T_22C", 44, 22, false, 5, ExecutionMode.FEASIBILITY_ONLY, 30},
                {"C_44T_22C_OPT", 44, 22, false, 1, ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 10},
                {"D_44T_22C_26R", 44, 22, true, 1, ExecutionMode.FEASIBILITY_ONLY, 25},
                {"D_44T_22C_26R", 44, 22, true, 3, ExecutionMode.FEASIBILITY_ONLY, 30},
                {"D_44T_22C_26R", 44, 22, true, 5, ExecutionMode.FEASIBILITY_ONLY, 35},
                {"E_60T_32C", 60, 32, false, 1, ExecutionMode.FEASIBILITY_ONLY, 30},
                {"E_60T_32C", 60, 32, false, 3, ExecutionMode.FEASIBILITY_ONLY, 35},
                {"E_60T_32C", 60, 32, false, 5, ExecutionMode.FEASIBILITY_ONLY, 45},
                {"E_60T_32C_OPT", 60, 32, false, 1, ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 12}
        };

        for (Object[] sc : scenarios) {
            String label = (String) sc[0];
            int teachers = (int) sc[1];
            int classes = (int) sc[2];
            boolean roomsOn = (boolean) sc[3];
            int alts = (int) sc[4];
            ExecutionMode mode = (ExecutionMode) sc[5];
            int budgetSec = (int) sc[6];

            SchedulingProblem prob = buildScaledSchool(teachers, classes, roomsOn);
            SchedulingOptions opts = new SchedulingOptions(
                    101L, 2, Duration.ofSeconds(budgetSec), 0.4, mode, alts);

            AtomicBoolean done = new AtomicBoolean(false);
            AtomicLong peakUsedBytes = new AtomicLong(usedHeapBytes());
            Thread sampler = new Thread(() -> {
                while (!done.get()) {
                    peakUsedBytes.accumulateAndGet(usedHeapBytes(), Math::max);
                    try {
                        Thread.sleep(20L);
                    } catch (InterruptedException e) {
                        return;
                    }
                }
            }, "f152-heap-sampler");
            sampler.setDaemon(true);
            sampler.start();

            long t0 = System.nanoTime();
            MultiAlternativeResult res = engine.solveAlternatives(prob, opts, CancellationToken.none());
            long wallMs = (System.nanoTime() - t0) / 1_000_000L;
            done.set(true);
            sampler.join(200L);

            long peakMB = peakUsedBytes.get() / (1024L * 1024L);
            System.out.printf(
                    "F152_BENCH %-15s mode=%-6s alts=%d/%d status=%-24s wallMs=%5d ttffMs=%4d peakHeapMB=%d%n",
                    label, mode == ExecutionMode.FEASIBILITY_ONLY ? "QUICK" : "OPT",
                    res.returnedAlternatives(), alts, res.overallStatus(),
                    wallMs, res.timeToFirstFeasibleNanos() / 1_000_000L, peakMB
            );

            assertThat(res.returnedAlternatives()).isGreaterThanOrEqualTo(1);
            assertThat(res.alternatives()).allMatch(a -> a.validation().valid() && a.validation().hardViolationCount() == 0);
            // Global deadline safety: never multiply budget across alternatives!
            assertThat(wallMs).isLessThan((budgetSec + 10L) * 1000L);
        }
    }

    @Test
    void fiveAlternativesShareOneGlobalDeadlineWithoutMultiplying() {
        CpSatSchedulingEngine engine = new CpSatSchedulingEngine();
        SchedulingProblem prob = buildScaledSchool(60, 32, false);
        SchedulingOptions opts = new SchedulingOptions(
                77L, 2, Duration.ofSeconds(4), 0.4, ExecutionMode.TWO_STAGE_FEASIBILITY_THEN_OPTIMIZE, 5);

        long t0 = System.nanoTime();
        MultiAlternativeResult res = engine.solveAlternatives(prob, opts, CancellationToken.none());
        long wallMs = (System.nanoTime() - t0) / 1_000_000L;

        System.out.printf("F152_DEADLINE_CHECK budget=4s alts=%d/5 status=%s wallMs=%d%n",
                res.returnedAlternatives(), res.overallStatus(), wallMs);
        // Must NEVER multiply 5 * 4s = 20s!
        assertThat(wallMs).isLessThan(10_000L);
        assertThat(res.overallStatus()).isNotEqualTo(SchedulingStatus.INTERNAL_ERROR);
    }

    private static long usedHeapBytes() {
        Runtime rt = Runtime.getRuntime();
        return rt.totalMemory() - rt.freeMemory();
    }

    private static SchedulingProblem buildScaledSchool(int teacherCount, int classCount, boolean roomsOn) {
        UUID schoolId = UUID.randomUUID();
        UUID yearId = UUID.randomUUID();
        int[] dayCounts = {9, 9, 9, 9, 5, 9}; // 50 periods/wk variable calendar
        List<UUID> dayIds = new ArrayList<>();
        List<TimeSlotSpec> slots = new ArrayList<>();
        for (int d = 0; d < dayCounts.length; d++) {
            UUID did = UUID.randomUUID();
            dayIds.add(did);
            for (int p = 1; p <= dayCounts[d]; p++) {
                slots.add(new TimeSlotSpec(UUID.randomUUID(), did, d + 1, p, p, 1,
                        String.format("%02d:00", 7 + p), String.format("%02d:45", 7 + p), p < dayCounts[d] && p != 3));
            }
        }

        List<RoomSpec> rooms = new ArrayList<>();
        List<UUID> homeRoomIds = new ArrayList<>();
        List<UUID> labIds = new ArrayList<>();
        if (roomsOn) {
            for (int c = 0; c < classCount; c++) {
                UUID rid = UUID.randomUUID();
                homeRoomIds.add(rid);
                rooms.add(new RoomSpec(rid, "R" + (101 + c), "REGULAR_CLASSROOM",
                        "Main", String.valueOf(1 + (c / 11)), 45, Set.of("board"), true, Set.of(), Set.of()));
            }
            for (int l = 0; l < 4; l++) {
                UUID lid = UUID.randomUUID();
                labIds.add(lid);
                rooms.add(new RoomSpec(lid, "LAB" + (l + 1), "COMPUTER_LAB",
                        "Lab", "G", 45, Set.of("pc"), true, Set.of(), Set.of()));
            }
        }

        UUID stdId = UUID.randomUUID();
        List<ClassSectionSpec> classes = new ArrayList<>();
        for (int c = 0; c < classCount; c++) {
            classes.add(new ClassSectionSpec(UUID.randomUUID(), stdId, "C" + (c + 1),
                    Set.of(), 40, roomsOn ? homeRoomIds.get(c) : null, Set.of()));
        }

        List<TeacherSpec> teachers = new ArrayList<>();
        for (int t = 0; t < teacherCount; t++) {
            teachers.add(new TeacherSpec(UUID.randomUUID(), false, 7, 36, null, null, 0, 0, 36,
                    Set.of(), Set.of(), Set.of()));
        }

        // 8 balanced subjects summing to 50 periods/class (5x7 + 2x6 + 1x3 = 50 -> actually 6x7 + 1x5 + 1x3 = 50)
        int[] weekly = {7, 7, 7, 7, 7, 7, 5, 3};
        List<UUID> subjectIds = new ArrayList<>();
        for (int s = 0; s < weekly.length; s++) subjectIds.add(UUID.randomUUID());

        int[] teacherLoad = new int[teacherCount];
        List<AssignmentSpec> assigns = new ArrayList<>();
        for (int c = 0; c < classCount; c++) {
            UUID cid = classes.get(c).classSectionId();
            for (int s = 0; s < weekly.length; s++) {
                int w = weekly[s];
                // Assign least-loaded eligible teacher
                int bestT = 0;
                for (int t = 1; t < teacherCount; t++) {
                    if (teacherLoad[t] < teacherLoad[bestT]) bestT = t;
                }
                teacherLoad[bestT] += w;
                RoomRequirementSpec rr = (roomsOn && s == 7)
                        ? new RoomRequirementSpec("COMPUTER_LAB", Set.of("pc"), null, null, false, true)
                        : null;
                int dbl = (s == 7) ? 1 : 0;
                int sgl = w - 2 * dbl;
                assigns.add(new AssignmentSpec(
                        UUID.randomUUID(), cid, stdId, subjectIds.get(s), teachers.get(bestT).teacherId(),
                        sgl, dbl, 0, 0, sgl, dbl, null, null, rr));
            }
        }

        return new SchedulingProblem(
                schoolId, yearId, 1, 1, true, DEFAULT_SOFT,
                List.of(1, 2, 3, 4, 5, 6), slots, teachers, classes, assigns,
                List.of(), List.of(), roomsOn, rooms, roomsOn ? DEFAULT_ROOM_SOFT : RoomSoftWeights.ZERO
        );
    }
}
